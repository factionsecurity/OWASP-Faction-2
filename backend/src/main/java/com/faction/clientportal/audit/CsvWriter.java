package com.faction.clientportal.audit;

/** Builds CSV rows that are safe to open in a spreadsheet. */
public final class CsvWriter {

    private CsvWriter() {}

    /** One row, without a line terminator. Null cells are empty. */
    public static String row(String... cells) {
        StringBuilder row = new StringBuilder();
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) row.append(',');
            row.append(cell(cells[i]));
        }
        return row.toString();
    }

    private static String cell(String value) {
        if (value == null || value.isEmpty()) return "";
        // A leading = + - or @ makes a spreadsheet run the cell as a formula, and a leading tab, carriage
        // return or line feed may be skipped before one (OWASP's list); a quote defuses it.
        if ("=+-@\t\r\n".indexOf(value.charAt(0)) >= 0) {
            value = "'" + value;
        }
        if (value.indexOf(',') >= 0 || value.indexOf('"') >= 0
                || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            return '"' + value.replace("\"", "\"\"") + '"';
        }
        return value;
    }
}
