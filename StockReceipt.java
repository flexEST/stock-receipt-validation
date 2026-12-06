import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.BiConsumer;

/** Reconcile append-only receiving events against one purchase-order snapshot. */
public final class StockReceipt {
    record Expected(String sku, long quantity) {}
    record Receipt(String id, String line, String sku, long quantity) {}
    record Issue(String status, String event, String line, String expectedSku,
                 String scannedSku, String expectedQty, String receivedQty, String delta) {
        String tsv() {
            return String.join("\t", status, event, line, expectedSku, scannedSku,
                               expectedQty, receivedQty, delta);
        }
    }

    static void read(Path path, String header, BiConsumer<String[], String> accept) throws IOException {
        try (var in = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            if (!header.equals(in.readLine())) {
                throw new IllegalArgumentException(path + ":1: expected header " + header.replace('\t', ' '));
            }
            String row;
            int number = 1;
            int columns = header.split("\t", -1).length;
            while ((row = in.readLine()) != null) {
                String position = path + ":" + (++number);
                if (row.isEmpty()) continue;
                String[] fields = row.split("\t", -1);
                if (fields.length != columns)
                    throw new IllegalArgumentException(position + ": expected " + columns + " tab-separated fields");
                for (String f : fields) {
                    if (f.isBlank() || !f.equals(f.strip()) || f.chars().anyMatch(Character::isISOControl))
                        throw new IllegalArgumentException(position + ": blank field, surrounding whitespace, or control character");
                }
                accept.accept(fields, position);
            }
        }
    }

    static long quantity(String value, String position) {
        try {
            long n = Long.parseLong(value);
            if (n > 0 && value.matches("[0-9]+")) return n;
        } catch (NumberFormatException ignored) {}
        throw new IllegalArgumentException(position + ": quantity must be a positive 64-bit integer");
    }

    static boolean reconcile(String[] args) throws IOException {
        var order = new TreeMap<String, Expected>();
        read(Path.of(args[0]), "line_id\tsku\tquantity", (r, pos) -> {
            if (order.putIfAbsent(r[0], new Expected(r[1], quantity(r[2], pos))) != null)
                throw new IllegalArgumentException(pos + ": duplicate purchase-order line " + r[0]);
        });
        if (order.isEmpty()) throw new IllegalArgumentException("purchase order has no line items");

        var events = new TreeMap<String, Receipt>();
        var repeated = new TreeSet<String>();
        for (int i = 1; i < args.length; i++) {
            read(Path.of(args[i]), "receipt_event_id\tline_id\tsku\tquantity", (r, pos) -> {
                var next = new Receipt(r[0], r[1], r[2], quantity(r[3], pos));
                var previous = events.putIfAbsent(next.id(), next);
                if (next.equals(previous)) repeated.add(next.id());
                else if (previous != null)
                    throw new IllegalArgumentException(pos + ": conflicting payload for receipt event " + next.id());
            });
        }

        var accepted = new TreeMap<String, Long>();
        var findings = new ArrayList<Issue>();
        for (Receipt r : events.values()) {
            var line = order.get(r.line());
            if (repeated.contains(r.id())) findings.add(eventIssue("DUPLICATE", r, line));
            if (line == null) findings.add(eventIssue("UNKNOWN_LINE", r, null));
            else if (!line.sku().equals(r.sku())) findings.add(eventIssue("SUBSTITUTE", r, line));
            else {
                try {
                    accepted.merge(r.line(), r.quantity(), Math::addExact);
                } catch (ArithmeticException e) {
                    throw new IllegalArgumentException("accepted quantity overflow for line " + r.line());
                }
            }
        }

        var summary = new ArrayList<Issue>();
        boolean clean = findings.isEmpty();
        for (var entry : order.entrySet()) {
            String id = entry.getKey();
            var line = entry.getValue();
            long received = accepted.getOrDefault(id, 0L);
            long delta = received - line.quantity();
            String status = delta < 0 ? "SHORT" : delta > 0 ? "EXCESS" : "MATCH";
            if (delta != 0) clean = false;
            summary.add(new Issue(status, "", id, line.sku(), line.sku(),
                                  Long.toString(line.quantity()), Long.toString(received), Long.toString(delta)));
        }

        System.out.println("status\treceipt_event_id\tline_id\texpected_sku\tscanned_sku\texpected_qty\treceived_qty\tdelta");
        for (var row : summary) System.out.println(row.tsv());
        for (var row : findings) System.out.println(row.tsv());
        return clean;
    }

    static Issue eventIssue(String status, Receipt r, Expected line) {
        return new Issue(status, r.id(), r.line(), line == null ? "" : line.sku(),
                         r.sku(), "", Long.toString(r.quantity()), "");
    }

    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("--help")) {
            System.out.println("Usage: java StockReceipt.java ORDER.tsv RECEIPT.tsv [RECEIPT.tsv ...]");
            return;
        }
        if (args.length < 2) {
            System.err.println("Usage: java StockReceipt.java ORDER.tsv RECEIPT.tsv [RECEIPT.tsv ...]");
            System.exit(1);
        }
        try {
            if (!reconcile(args)) System.exit(2);
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("stock-receipt-validation: " + e.getMessage());
            System.exit(1);
        }
    }
}
