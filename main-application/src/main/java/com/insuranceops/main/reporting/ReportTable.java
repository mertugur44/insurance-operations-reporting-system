package com.insuranceops.main.reporting;

import java.util.List;

record ReportTable(String title, List<Column> columns, List<List<?>> rows) {
    enum Kind { TEXT, DATE, MONTH, COUNT, MONEY }

    record Column(String header, int width, Kind kind) {
        static Column text(String header, int width) {
            return new Column(header, width, Kind.TEXT);
        }

        static Column date(String header) {
            return new Column(header, 77, Kind.DATE);
        }

        static Column month(String header) {
            return new Column(header, 81, Kind.MONTH);
        }

        static Column count(String header, int width) {
            return new Column(header, width, Kind.COUNT);
        }

        static Column money(String header, int width) {
            return new Column(header, width, Kind.MONEY);
        }
    }
}
