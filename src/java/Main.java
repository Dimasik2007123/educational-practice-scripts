import java.sql.SQLException;
import java.time.LocalDate;
import java.time.DateTimeException;
import java.util.*;

/** Console entry point; data is read from and written to PostgreSQL. */
public final class Main {
    private Main() {}
    private static void help() {
        System.out.println("Commands (dates: YYYY-MM-DD):");
        System.out.println("  search <date>");
        System.out.println("  book <objectId> <clientId> <employeeId> <date>");
        System.out.println("  sale <employeeId> <clientId> <contractTypeId> <date> <objectId:price>...");
        System.out.println("  certificate <saleItemId> <date>");
        System.out.println("  keys <certificateId> <date> <keysTypeId>");
        System.out.println("  report <startDate> <endDate>");
    }
    private static int number(String value) { return Integer.parseInt(value); }
    private static void requireCount(String[] args, int count) {
        if (args.length != count) throw new IllegalArgumentException("Incorrect number of arguments; use help");
    }
    public static void main(String[] args) {
        if (args.length == 0 || args[0].equals("help")) { help(); return; }
        try {
            PostgresRepository db = PostgresRepository.fromEnvironment();
            switch (args[0]) {
                case "search": {
                    requireCount(args, 2);
                    List<RealEstateObject> objects = db.search(Map.of("available_on", LocalDate.parse(args[1]).toString()));
                    System.out.println("Objects: " + objects.stream().map(RealEstateObject::getId).toList());
                    break;
                }
                case "book": {
                    requireCount(args, 5);
                    Booking b = db.book(number(args[1]), number(args[2]), number(args[3]), LocalDate.parse(args[4]));
                    System.out.println("Booking " + b.getId() + "; object " + b.getRealEstateObjectId() + "; until " + b.getExpirationDate());
                    break;
                }
                case "sale": {
                    if (args.length < 6) throw new IllegalArgumentException("A sale requires at least one objectId:price");
                    List<Map.Entry<Integer,Long>> items = new ArrayList<>();
                    for (int i=5; i<args.length; i++) {
                        String[] parts=args[i].split(":", -1);
                        if (parts.length != 2) throw new IllegalArgumentException("Use objectId:price");
                        items.add(Map.entry(number(parts[0]), Long.parseLong(parts[1])));
                    }
                    Sale sale = db.sell(number(args[1]),number(args[2]),number(args[3]),LocalDate.parse(args[4]),null,items);
                    System.out.println("Sale " + sale.getId() + "; total " + sale.calculateTotal());
                    for (SaleItem item : sale.getItems()) System.out.println("Sale item " + item.getId() + "; object " + item.getRealEstateObjectId());
                    break;
                }
                case "certificate": {
                    requireCount(args, 3);
                    AcceptanceCertificate cert = db.registerCertificate(number(args[1]), LocalDate.parse(args[2]));
                    System.out.println("Certificate " + cert.getId() + "; sale item " + cert.getSaleItemId());
                    break;
                }
                case "keys": {
                    requireCount(args, 4);
                    Keys key = db.issueKeys(number(args[1]), LocalDate.parse(args[2]), number(args[3]));
                    System.out.println("Keys " + key.getId() + "; locker code " + key.getLockerCode());
                    break;
                }
                case "report": {
                    requireCount(args, 3);
                    Map<String,Object> report = db.report(LocalDate.parse(args[1]),LocalDate.parse(args[2]));
                    System.out.println("Sales: " + report.get("sales_count") + "; total: " + report.get("sales_total"));
                    for (Object row : (List<?>) report.get("rows")) System.out.println(row);
                    break;
                }
                default: throw new IllegalArgumentException("Unknown command; use help");
            }
        } catch (IllegalArgumentException | DateTimeException | SQLException error) {
            System.err.println("Error: " + error.getMessage());
            System.exit(1);
        }
    }
}
