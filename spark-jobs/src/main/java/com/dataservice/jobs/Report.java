package com.dataservice.jobs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.apache.spark.sql.Row;

/** Builds the result.json document shown by the application. */
final class Report {

    final ObjectNode json = new ObjectMapper().createObjectNode();
    final ObjectNode summary = json.putObject("summary");
    private final ArrayNode tables = json.putArray("tables");

    ArrayNode table(String title, List<String> columns) {
        ObjectNode table = tables.addObject();
        table.put("title", title);
        ArrayNode header = table.putArray("columns");
        columns.forEach(header::add);
        return table.putArray("rows");
    }

    static void addRow(ArrayNode rows, Object... values) {
        ArrayNode row = rows.addArray();
        for (Object value : values) {
            Io.addValue(row, value);
        }
    }

    static void addRows(ArrayNode rows, List<Row> data) {
        for (Row item : data) {
            ArrayNode row = rows.addArray();
            for (int i = 0; i < item.length(); i++) {
                Io.addValue(row, item.get(i));
            }
        }
    }

    void barChart(int table, int x, int y) {
        json.putObject("chart").put("type", "bar").put("table", table).put("x", x).put("y", y);
    }
}
