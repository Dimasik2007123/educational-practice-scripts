import java.sql.*;
import java.time.LocalDate;
import java.util.*;

/** JDBC persistence for the existing KT3 domain operations. */
public final class PostgresRepository {
    private static final List<String> TABLES = List.of("position", "employee", "client",
        "real_estate_type", "real_estate_status", "construction_status", "contract_type",
        "keys_type", "real_estate_object", "booking", "sale", "sale_item",
        "acceptance_certificate", "keys", "acceptance_certificate_item");
    private final String url, user, password;

    public PostgresRepository(String url, String user, String password) {
        this.url = Objects.requireNonNull(url); this.user = Objects.requireNonNull(user);
        this.password = Objects.requireNonNull(password);
    }
    public static PostgresRepository fromEnvironment() {
        String url = System.getenv("KT4_DB_URL"), user = System.getenv("KT4_DB_USER"), password = System.getenv("KT4_DB_PASSWORD");
        if (url == null || url.isBlank() || user == null || user.isBlank() || password == null)
            throw new IllegalArgumentException("Set KT4_DB_URL, KT4_DB_USER and KT4_DB_PASSWORD; see README");
        return new PostgresRepository(url, user, password);
    }
    private Connection connect() throws SQLException { return DriverManager.getConnection(url, user, password); }
    @FunctionalInterface private interface Work<T> { T run(Connection connection) throws SQLException; }
    private <T> T transaction(boolean write, Work<T> operation) throws SQLException {
        try (Connection c = connect()) {
            c.setAutoCommit(false);
            if (!write) { c.setReadOnly(true); c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ); }
            try {
                if (write) {
                    // All modifying operations through this application serialize their checks and writes.
                    try (PreparedStatement lock = c.prepareStatement("SELECT pg_advisory_xact_lock(?)")) {
                        lock.setLong(1, 73104204L); lock.execute();
                    }
                }
                T result = operation.run(c); c.commit(); return result;
            } catch (SQLException | RuntimeException error) {
                try { c.rollback(); } catch (SQLException rollbackError) { error.addSuppressed(rollbackError); }
                throw error;
            }
        }
    }
    private static AgencyData load(Connection c) throws SQLException {
        Map<String,Object> data = new LinkedHashMap<>();
        for (String table : TABLES) {
            List<Map<String,Object>> rows = new ArrayList<>();
            String order = table.equals("acceptance_certificate_item") ? "acceptance_certificate_id, keys_id" : "id";
            // Table and sort names come exclusively from the constants above.
            try (PreparedStatement stmt = c.prepareStatement("SELECT * FROM " + table + " ORDER BY " + order);
                 ResultSet rs = stmt.executeQuery()) {
                ResultSetMetaData meta = rs.getMetaData();
                while (rs.next()) {
                    Map<String,Object> row = new LinkedHashMap<>();
                    for (int i=1; i<=meta.getColumnCount(); i++) {
                        Object value = rs.getObject(i);
                        if (value instanceof java.sql.Date) value = ((java.sql.Date)value).toLocalDate().toString();
                        row.put(meta.getColumnLabel(i), value);
                    }
                    rows.add(row);
                }
            }
            data.put(table, rows);
        }
        return AgencyData.fromRows(data);
    }
    private static void execute(Connection c, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = c.prepareStatement(sql)) {
            for (int i=0; i<values.length; i++) statement.setObject(i+1, values[i]);
            statement.executeUpdate();
        }
    }
    private static void filter(StringBuilder sql, List<Object> values, Map<String,Object> criteria,
                               String key, String clause, boolean date) {
        Object value = criteria.get(key);
        if (value != null) {
            sql.append(" AND ").append(clause);
            values.add(date ? LocalDate.parse(value.toString()) : value);
        }
    }
    public List<RealEstateObject> search(Map<String,Object> criteria) throws SQLException {
        Objects.requireNonNull(criteria);
        return transaction(false, c -> {
            StringBuilder sql = new StringBuilder("SELECT o.* FROM real_estate_object o WHERE 1=1");
            List<Object> values = new ArrayList<>();
            filter(sql,values,criteria,"floor","o.floor = ?",false);
            filter(sql,values,criteria,"rooms_count","o.rooms_count = ?",false);
            filter(sql,values,criteria,"city","o.city = ?",false);
            filter(sql,values,criteria,"min_price","o.price >= ?",false);
            filter(sql,values,criteria,"max_price","o.price <= ?",false);
            filter(sql,values,criteria,"min_area","o.total_area >= ?",false);
            filter(sql,values,criteria,"max_area","o.total_area <= ?",false);
            filter(sql,values,criteria,"type_id","o.real_estate_type_id = ?",false);
            Object date = criteria.get("available_on"), status = criteria.get("real_estate_status_id");
            if (date == null || !(status instanceof Number) || ((Number)status).doubleValue() != 2.0)
                filter(sql,values,criteria,"real_estate_status_id","o.real_estate_status_id = ?",false);
            filter(sql,values,criteria,"construction_status_id","o.construction_status_id = ?",false);
            filter(sql,values,criteria,"min_completion_date","o.completion_date >= ?",true);
            filter(sql,values,criteria,"max_completion_date","o.completion_date <= ?",true);
            if (date != null) {
                LocalDate start = LocalDate.parse(date.toString());
                sql.append(" AND o.real_estate_status_id IN (2,3)");
                sql.append(" AND EXISTS (SELECT 1 FROM construction_status cs WHERE cs.id=o.construction_status_id AND cs.is_available_for_sale)");
                sql.append(" AND NOT EXISTS (SELECT 1 FROM booking b WHERE b.real_estate_object_id=o.id AND b.status='active' AND b.booking_date<=? AND b.expiration_date>=?)");
                values.add(start.plusDays(14)); values.add(start);
            }
            sql.append(" ORDER BY o.id");
            try (PreparedStatement stmt=c.prepareStatement(sql.toString())) {
                for (int i=0; i<values.size(); i++) stmt.setObject(i+1,values.get(i));
                List<RealEstateObject> result = new ArrayList<>();
                try (ResultSet rs=stmt.executeQuery()) {
                    ResultSetMetaData meta=rs.getMetaData();
                    while (rs.next()) {
                        Map<String,Object> row=new LinkedHashMap<>();
                        for (int i=1; i<=meta.getColumnCount(); i++) {
                            Object value=rs.getObject(i);
                            if (value instanceof java.sql.Date) value=((java.sql.Date)value).toLocalDate().toString();
                            row.put(meta.getColumnLabel(i),value);
                        }
                        result.add(new RealEstateObject(row));
                    }
                }
                return result;
            }
        });
    }
    public Booking book(int objectId, int clientId, int employeeId, LocalDate date) throws SQLException {
        return transaction(true, c -> {
            AgencyData d = load(c);
            Booking b = d.prepareBooking(objectId,clientId,employeeId,date).bookObject(d);
            execute(c,"INSERT INTO booking (id,booking_date,expiration_date,client_id,employee_id,real_estate_object_id,status) VALUES (?,?,?,?,?,?,?)",
                b.getId(),b.getBookingDate(),b.getExpirationDate(),b.getClientId(),b.getEmployeeId(),b.getRealEstateObjectId(),b.getStatus());
            execute(c,"UPDATE real_estate_object SET real_estate_status_id=? WHERE id=?",3,objectId);
            return b;
        });
    }
    public Sale sell(int employeeId, int clientId, int contractTypeId, LocalDate date,
                     String notes, List<Map.Entry<Integer,Long>> items) throws SQLException {
        return transaction(true, c -> {
            AgencyData d = load(c);
            Sale sale = d.prepareSale(employeeId,clientId,contractTypeId,date,notes).createSale(d,items);
            execute(c,"INSERT INTO sale (id,sale_date,employee_id,client_id,contract_type_id,notes) VALUES (?,?,?,?,?,?)",
                sale.getId(),sale.getSaleDate(),sale.getEmployeeId(),sale.getClientId(),sale.getContractTypeId(),sale.getNotes());
            for (SaleItem item : sale.getItems()) {
                execute(c,"INSERT INTO sale_item (id,sale_id,real_estate_object_id,price,line_number) VALUES (?,?,?,?,?)",
                    item.getId(),item.getSaleId(),item.getRealEstateObjectId(),item.getPrice(),item.getLineNumber());
                execute(c,"UPDATE real_estate_object SET real_estate_status_id=? WHERE id=?",4,item.getRealEstateObjectId());
            }
            for (Booking b : d.bookings())
                execute(c,"UPDATE booking SET status=? WHERE id=?",b.getStatus(),b.getId());
            return sale;
        });
    }
    public AcceptanceCertificate registerCertificate(int saleItemId, LocalDate date) throws SQLException {
        return transaction(true, c -> {
            AgencyData d=load(c);
            SaleItem item=AgencyData.require(d.saleItems(),SaleItem::getId,saleItemId,"Sale item");
            AcceptanceCertificate certificate=item.registerCertificate(d,date);
            execute(c,"INSERT INTO acceptance_certificate (id,issue_date,sale_item_id) VALUES (?,?,?)",
                certificate.getId(),certificate.getIssueDate(),certificate.getSaleItemId());
            return certificate;
        });
    }
    public Keys issueKeys(int certificateId, LocalDate date, int keysTypeId) throws SQLException {
        return transaction(true, c -> {
            AgencyData d=load(c);
            AcceptanceCertificate cert=AgencyData.require(d.certificates(),AcceptanceCertificate::getId,certificateId,"Certificate");
            Keys key=cert.generateKeyCode(d,date,keysTypeId);
            AcceptanceCertificateItem item=d.certificateItems().stream().filter(x -> x.getKeysId()==key.getId()).findFirst().orElseThrow();
            execute(c,"INSERT INTO keys (id,real_estate_object_id,key_set_number,quantity,issue_date,locker_code,keys_type_id) VALUES (?,?,?,?,?,?,?)",
                key.getId(),key.getRealEstateObjectId(),key.getKeySetNumber(),key.getQuantity(),key.getIssueDate(),key.getLockerCode(),key.getKeysTypeId());
            execute(c,"INSERT INTO acceptance_certificate_item (acceptance_certificate_id,keys_id,line_number) VALUES (?,?,?)",
                item.getAcceptanceCertificateId(),item.getKeysId(),item.getLineNumber());
            return key;
        });
    }
    public Map<String,Object> report(LocalDate start, LocalDate end) throws SQLException {
        Objects.requireNonNull(start); Objects.requireNonNull(end);
        if (start.isAfter(end)) throw new IllegalArgumentException("Start date after end date");
        return transaction(false, c -> {
            String sql="SELECT s.id,s.sale_date,s.client_id,COALESCE(SUM(i.price),0) AS total "
                + "FROM sale s LEFT JOIN sale_item i ON i.sale_id=s.id WHERE s.sale_date BETWEEN ? AND ? "
                + "GROUP BY s.id,s.sale_date,s.client_id ORDER BY s.id";
            List<Map<String,Object>> rows=new ArrayList<>(); long total=0;
            try (PreparedStatement stmt=c.prepareStatement(sql)) {
                stmt.setObject(1,start); stmt.setObject(2,end);
                try (ResultSet rs=stmt.executeQuery()) {
                    while (rs.next()) {
                        long amount=rs.getLong("total"); total=Math.addExact(total,amount);
                        rows.add(Map.of("sale_id",rs.getInt("id"),"sale_date",rs.getDate("sale_date").toLocalDate(),
                            "client_id",rs.getInt("client_id"),"total",amount));
                    }
                }
            }
            return Map.of("rows",rows,"sales_count",rows.size(),"sales_total",total);
        });
    }
}
