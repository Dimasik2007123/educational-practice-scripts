import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;

/** Reproducible PostgreSQL integration checks in an isolated temporary schema. */
public final class IntegrationVerification {
    private static final LocalDate DAY=LocalDate.parse("2026-10-13");
    private static int passed;
    @FunctionalInterface interface Checked { void run() throws Exception; }
    private static void check(boolean ok, String id, String detail) {
        if (!ok) throw new AssertionError(id + " FAILED: " + detail);
        passed++; System.out.println(id + " PASS: " + detail);
    }
    private static void rejects(Checked work, String id) throws Exception {
        try { work.run(); } catch (IllegalArgumentException | SQLException expected) {
            passed++; System.out.println(id + " PASS: rejected; " + expected.getClass().getSimpleName()); return;
        }
        throw new AssertionError(id + " FAILED: operation was not rejected");
    }
    private static int scalar(String url,String user,String password,String sql) throws SQLException {
        try (Connection c=DriverManager.getConnection(url,user,password);
             Statement s=c.createStatement(); ResultSet rs=s.executeQuery(sql)) {
            rs.next(); return rs.getInt(1);
        }
    }
    private static void exec(String url,String user,String password,String sql) throws SQLException {
        try (Connection c=DriverManager.getConnection(url,user,password); Statement s=c.createStatement()) { s.execute(sql); }
    }
    private static List<Integer> ids(List<RealEstateObject> values) { return values.stream().map(RealEstateObject::getId).toList(); }
    private static boolean concurrentBook(PostgresRepository db,int client) throws Exception {
        try { db.book(6,client,1,DAY); return true; }
        catch (IllegalArgumentException | SQLException expected) { return false; }
    }
    public static void main(String[] args) throws Exception {
        String base=System.getenv("KT4_TEST_DB_URL"), user=System.getenv("KT4_DB_USER"), password=System.getenv("KT4_DB_PASSWORD");
        if (base==null || user==null || password==null) throw new IllegalArgumentException("Set KT4_TEST_DB_URL, KT4_DB_USER and KT4_DB_PASSWORD");
        String schema="kt4_test_" + UUID.randomUUID().toString().replace("-","");
        String url=base+(base.contains("?")?"&":"?")+"currentSchema="+schema+",public";
        exec(base,user,password,"CREATE SCHEMA " + schema);
        try {
            exec(url,user,password,Files.readString(Path.of("db/schema.sql")));
            exec(url,user,password,Files.readString(Path.of("db/seed.sql")));
            PostgresRepository db=new PostgresRepository(url,user,password);
            check(ids(db.search(Map.of("available_on",DAY.toString(),"real_estate_status_id",2))).equals(List.of(1,3,6)),
                "S01","search on 2026-10-13: [1, 3, 6]");
            check(!ids(db.search(Map.of("available_on","2026-10-24"))).contains(2)
                && ids(db.search(Map.of("available_on","2026-10-25"))).contains(2),"S02","booking end date inclusive; next day available");
            check(ids(db.search(Map.of("city","Москва","min_price",7000000,"max_price",8500000))).equals(List.of(1,2,3,4)),
                "S03","ordinary price and city filters match KT3");
            check(ids(db.search(Map.of("city","no such city"))).isEmpty(),"S04","empty search result");
            String searchJava=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
            ProcessBuilder searchProcess=new ProcessBuilder(searchJava,"-cp",System.getProperty("java.class.path"),"Main",
                "search","-","city=Москва","min_price=7000000","max_price=8500000").redirectErrorStream(true);
            searchProcess.environment().put("KT4_DB_URL",url);
            searchProcess.environment().put("KT4_DB_USER",user);
            searchProcess.environment().put("KT4_DB_PASSWORD",password);
            Process cliSearch=searchProcess.start();
            String searchOutput=new String(cliSearch.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            check(cliSearch.waitFor()==0 && searchOutput.contains("Objects: [1, 2, 3, 4]"),
                "S05","console search accepts city and price filters");
            Booking booking=db.book(1,1,1,DAY);
            check(booking.getId()==4 && booking.getExpirationDate().equals(DAY.plusDays(14))
                && scalar(url,user,password,"SELECT real_estate_status_id FROM real_estate_object WHERE id=1")==3,
                "B01","booking 4 persisted; object status 3");
            int bookings=scalar(url,user,password,"SELECT COUNT(*) FROM booking");
            rejects(() -> db.book(1,2,1,DAY),"B02");
            rejects(() -> db.book(6,999,1,DAY),"B03");
            check(scalar(url,user,password,"SELECT COUNT(*) FROM booking")==bookings,"B04","rejected bookings changed no rows");
            rejects(() -> exec(url,user,password,"INSERT INTO booking (id,booking_date,expiration_date,client_id,employee_id,real_estate_object_id,status) VALUES (999,'2026-10-13','2026-10-27',2,1,1,'active')"),"B06");
            check(scalar(url,user,password,"SELECT COUNT(*) FROM booking WHERE id=999")==0,"B07","database rejected direct conflicting SQL insert");
            ExecutorService pool=Executors.newFixedThreadPool(2);
            int winningClient;
            try {
                Future<Boolean> a=pool.submit(() -> concurrentBook(db,1)), b=pool.submit(() -> concurrentBook(db,2));
                boolean first=a.get(), second=b.get();
                check((first ^ second) && scalar(url,user,password,"SELECT COUNT(*) FROM booking WHERE real_estate_object_id=6 AND status='active'")==1,
                    "B05","two concurrent bookings: exactly one succeeded and persisted");
                winningClient=first ? 1 : 2;
            } finally { pool.shutdownNow(); }
            int sales=scalar(url,user,password,"SELECT COUNT(*) FROM sale");
            int saleItems=scalar(url,user,password,"SELECT COUNT(*) FROM sale_item");
            rejects(() -> db.sell(1,1,1,DAY,null,List.of(Map.entry(1,8000000L),Map.entry(1,7000000L))),"D01");
            // Deliberately cause a SQL failure after the sale and first position have been inserted.
            exec(url,user,password,"ALTER TABLE sale_item ADD CONSTRAINT test_price_limit CHECK (price < 10000000)");
            rejects(() -> db.sell(1,1,1,DAY,null,List.of(Map.entry(1,8000000L),Map.entry(3,11000000L))),"D02");
            check(scalar(url,user,password,"SELECT COUNT(*) FROM sale")==sales
                && scalar(url,user,password,"SELECT COUNT(*) FROM sale_item")==saleItems
                && scalar(url,user,password,"SELECT real_estate_status_id FROM real_estate_object WHERE id=1")==3
                && scalar(url,user,password,"SELECT COUNT(*) FROM booking WHERE id=4 AND status='active'")==1,
                "D03","SQL error rolled back sale, items, object and booking");
            exec(url,user,password,"ALTER TABLE sale_item DROP CONSTRAINT test_price_limit");
            Sale sale=db.sell(1,1,1,DAY,null,List.of(Map.entry(1,8000000L),Map.entry(3,7000000L)));
            check(sale.getId()==2 && sale.calculateTotal()==15000000L
                && scalar(url,user,password,"SELECT COUNT(*) FROM sale_item WHERE sale_id=2")==2
                && scalar(url,user,password,"SELECT COUNT(*) FROM booking WHERE id=4 AND status='fulfilled'")==1,
                "D04","sale 2, two items, 15000000, booking fulfilled");
            PostgresRepository restarted=new PostgresRepository(url,user,password);
            Map<String,Object> result=restarted.report(LocalDate.parse("2026-01-01"),DAY);
            check(result.get("sales_count").equals(2) && result.get("sales_total").equals(24000000L),
                "R01","new connection: two sales, total 24000000");
            String javaCommand=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
            ProcessBuilder process=new ProcessBuilder(javaCommand,"-cp",System.getProperty("java.class.path"),"Main",
                "report","2026-01-01",DAY.toString()).redirectErrorStream(true);
            process.environment().put("KT4_DB_URL",url);
            process.environment().put("KT4_DB_USER",user);
            process.environment().put("KT4_DB_PASSWORD",password);
            Process restartedProcess=process.start();
            String output=new String(restartedProcess.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            check(restartedProcess.waitFor()==0 && output.contains("Sales: 2; total: 24000000"),
                "R05","fresh Java process reads two sales and 24000000 from PostgreSQL");
            ProcessBuilder invalid=new ProcessBuilder(javaCommand,"-cp",System.getProperty("java.class.path"),"Main",
                "search","not-a-date").redirectErrorStream(true);
            invalid.environment().put("KT4_DB_URL",url);
            invalid.environment().put("KT4_DB_USER",user);
            invalid.environment().put("KT4_DB_PASSWORD",password);
            Process invalidProcess=invalid.start();
            String invalidOutput=new String(invalidProcess.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            check(invalidProcess.waitFor()!=0 && invalidOutput.startsWith("Error:") && !invalidOutput.contains("Exception in thread"),
                "X01","invalid date produces an error without a stack trace");
            check(restarted.report(DAY,DAY).get("sales_total").equals(15000000L),"R02","inclusive boundary date");
            check(restarted.report(LocalDate.parse("2020-01-01"),LocalDate.parse("2020-12-31")).get("sales_count").equals(0),
                "R03","empty period: zero sales");
            rejects(() -> restarted.report(DAY,DAY.minusDays(1)),"R04");
            int itemId=sale.getItems().get(0).getId();
            int certificates=scalar(url,user,password,"SELECT COUNT(*) FROM acceptance_certificate");
            rejects(() -> db.registerCertificate(itemId,DAY.minusDays(1)),"K01");
            check(scalar(url,user,password,"SELECT COUNT(*) FROM acceptance_certificate")==certificates,"K02","invalid certificate not persisted");
            AcceptanceCertificate cert=db.registerCertificate(itemId,DAY);
            rejects(() -> db.registerCertificate(itemId,DAY),"K03");
            rejects(() -> db.issueKeys(cert.getId(),DAY.minusDays(1),1),"K04");
            Keys key=db.issueKeys(cert.getId(),DAY,1);
            check(key.getLockerCode()>=100000 && key.getLockerCode()<=999999
                && scalar(url,user,password,"SELECT COUNT(*) FROM acceptance_certificate_item WHERE keys_id="+key.getId())==1,
                "K05","six-digit key and certificate item persisted");
            rejects(() -> db.issueKeys(cert.getId(),DAY,1),"K06");
            check(scalar(url,user,password,"SELECT COUNT(*) FROM keys WHERE id="+key.getId())==1,
                "K07","duplicate key request changed no rows");
            rejects(() -> db.book(2,1,1,LocalDate.parse("2026-10-24")),"B08");
            Booking next=db.book(2,1,1,LocalDate.parse("2026-10-25"));
            check(next.getBookingDate().equals(LocalDate.parse("2026-10-25")),"B09","first day after previous booking is accepted");
            rejects(() -> db.sell(1,winningClient,1,DAY,null,List.of(Map.entry(6,0L))),"D05");
            Sale cheapest=db.sell(1,winningClient,1,DAY,null,List.of(Map.entry(6,1L)));
            check(cheapest.calculateTotal()==1 && scalar(url,user,password,"SELECT COUNT(*) FROM sale_item WHERE real_estate_object_id=6 AND price=1")==1,
                "D06","minimum positive price 1 is saved");
            rejects(() -> exec(url,user,password,"INSERT INTO keys (id,real_estate_object_id,key_set_number,quantity,issue_date,locker_code,keys_type_id) VALUES (997,3,997,1,'2026-10-13',99999,1)"),"K08");
            rejects(() -> exec(url,user,password,"INSERT INTO keys (id,real_estate_object_id,key_set_number,quantity,issue_date,locker_code,keys_type_id) VALUES (997,3,997,1,'2026-10-13',1000000,1)"),"K09");
            exec(url,user,password,"INSERT INTO keys (id,real_estate_object_id,key_set_number,quantity,issue_date,locker_code,keys_type_id) VALUES (997,3,997,1,'2026-10-13',999999,1)");
            check(scalar(url,user,password,"SELECT COUNT(*) FROM keys WHERE locker_code IN (100000,999999)")==2,
                "K10","both six-digit boundaries are accepted by database constraints");
            System.out.println("TOTAL: " + passed + " checks passed; all SQL changes persisted across connections.");
        } finally {
            // Only the randomly named schema created by this run is removed.
            exec(base,user,password,"DROP SCHEMA " + schema + " CASCADE");
        }
    }
}
