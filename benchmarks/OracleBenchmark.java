import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/** Run from the repository root against the disposable benchmark schema. */
class OracleBenchmark {
    static final Path SOURCE = Path.of("main-application/src/main/java/com/insuranceops/main");
    static final int WARMUPS = 3;
    static final int RUNS = 20;

    static String block(String filename, String marker) throws Exception {
        String text = Files.readString(SOURCE.resolve(filename + ".java"));
        int start = text.indexOf(marker);
        if (start < 0) throw new IllegalStateException(marker);
        start = text.indexOf("\"\"\"", start) + 3;
        return text.substring(start, text.indexOf("\"\"\"", start)).stripIndent();
    }

    static String report(String method, String prefix) throws Exception {
        String source = "reporting/ReportRepository";
        String sql = prefix + block(source, "List<" + method + ">");
        return sql.replace(":fromDate", "DATE '2025-02-01'").replace(":untilDate", "DATE '2025-02-04'")
                .replace(":product", "NULL") + " FETCH FIRST 10001 ROWS ONLY";
    }

    static long gets(Connection db) throws Exception {
        try (var statement = db.createStatement();
             var rows = statement.executeQuery("""
                SELECT value FROM v$mystat m JOIN v$statname s ON s.statistic# = m.statistic#
                WHERE s.name = 'session logical reads'
                """)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    static void execute(Connection db, String sql, String name, Path output) throws Exception {
        String tag = "/* mu_bench_" + name + " */ ";
        String query = tag + sql.strip();
        String reference = null;
        var elapsed = new double[RUNS];
        var reads = new long[RUNS];
        try (var statement = db.prepareStatement(query)) {
            statement.setFetchSize(500);
            for (int run = -WARMUPS; run < RUNS; run++) {
                long before = gets(db);
                long started = System.nanoTime();
                StringBuilder result = new StringBuilder();
                int count = 0;
                if (statement.execute()) {
                    try (var rows = statement.getResultSet()) {
                        int columns = rows.getMetaData().getColumnCount();
                        while (rows.next()) {
                            count++;
                            for (int i = 1; i <= columns; i++) {
                                int type = rows.getMetaData().getColumnType(i);
                                Object value;
                                if (type == Types.TIMESTAMP_WITH_TIMEZONE || type == -101) {
                                    byte[] raw = rows.getBytes(i);
                                    value = raw == null ? null : HexFormat.of().formatHex(raw);
                                } else {
                                    value = rows.getString(i);
                                }
                                result.append(value).append('|');
                            }
                            result.append('\n');
                        }
                    }
                } else {
                    count = statement.getUpdateCount();
                    result.append(count);
                }
                long duration = System.nanoTime() - started;
                long buffers = gets(db) - before;
                db.rollback();
                String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(result.toString().getBytes(StandardCharsets.UTF_8)));
                if (reference == null) {
                    reference = digest;
                }
                if (!reference.equals(digest)) {
                    throw new IllegalStateException("Result changed for " + name);
                }
                if (run >= 0) {
                    elapsed[run] = duration / 1000000.0;
                    reads[run] = buffers;
                    System.out.printf(Locale.ROOT, "%s %d %.3f %d %d %s%n", name, run + 1, elapsed[run], buffers, count, digest);
                }
            }
        }
        Arrays.sort(elapsed);
        Arrays.sort(reads);
        System.out.printf(Locale.ROOT, "MEDIAN %s %.3f %.1f%n", name,
                (elapsed[9] + elapsed[10]) / 2, (reads[9] + reads[10]) / 2.0);
        capturePlan(db, tag, name, output);
    }

    static void capturePlan(Connection db, String tag, String name, Path output) throws Exception {
        String planSql = """
                SELECT plan_table_output FROM TABLE(DBMS_XPLAN.DISPLAY_CURSOR(
                    (SELECT sql_id FROM v$sql WHERE INSTR(sql_text, ?) = 1 ORDER BY last_active_time DESC
                     FETCH FIRST 1 ROW ONLY), NULL, 'TYPICAL'))
                """;
        try (var stmt = db.prepareStatement(planSql)) {
            // SQL_TEXT may truncate longer statements. Match the literal prefix, including underscores.
            stmt.setString(1, tag);
            var plan = new StringBuilder();
            try (var rows = stmt.executeQuery()) {
                while (rows.next()) plan.append(rows.getString(1)).append('\n');
            }
            if (!plan.toString().contains(tag)) {
                throw new IllegalStateException("Missing plan for " + name);
            }
            Files.writeString(output.resolve(name + ".txt"), plan.toString());
        }
    }

    public static void main(String[] args) throws Exception {
        var output = Path.of(args[0]);
        Files.createDirectories(output);
        var password = Objects.requireNonNull(System.getenv("ORACLE_APP_PASSWORD"));
        try (var db = DriverManager.getConnection("jdbc:oracle:thin:@//127.0.0.1:1538/FREEPDB1", "insurance", password)) {
            try (var statement = db.createStatement()) {
                statement.execute("ALTER SESSION SET TIME_ZONE = '+00:00'");
            }
            db.setAutoCommit(false);
            String reporting = "reporting/ReportRepository";
            String selected = block(reporting, "String SELECTED_POLICIES");
            String policies = block(reporting, "String POLICIES").formatted(block("operations/PolicyDisplayNumber", "String SQL"));
            String reference = "'ODM-' || TO_CHAR(pay.due_on,'YYYY') || '-' || CASE WHEN pay.id < 1000000 "
                    + "THEN TO_CHAR(pay.id,'FM000000') ELSE TO_CHAR(pay.id) END";
            execute(db, report("CurrencyTotals", selected), "totals", output);
            execute(db, report("Payment", policies).formatted(reference), "payments", output);
            execute(db, block("batch/BatchOperationsRepository", "int markOverduePayments")
                    .replace(":asOf", "DATE '2025-02-01'"), "overdue", output);
            execute(db, """
                INSERT INTO payment (policy_id, amount, due_on)
                SELECT id, 50, DATE '2025-02-01' FROM policy WHERE id <= 10000
                """, "writes", output);
        }
    }
}
