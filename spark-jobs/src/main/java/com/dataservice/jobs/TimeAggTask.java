package com.dataservice.jobs;

import static org.apache.spark.sql.functions.avg;
import static org.apache.spark.sql.functions.col;
import static org.apache.spark.sql.functions.count;
import static org.apache.spark.sql.functions.date_format;
import static org.apache.spark.sql.functions.dayofweek;
import static org.apache.spark.sql.functions.hour;
import static org.apache.spark.sql.functions.lit;
import static org.apache.spark.sql.functions.sum;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.apache.spark.sql.Column;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.types.DataType;
import org.apache.spark.sql.types.DataTypes;

/** Counts and totals per hour of day, day of week or month. */
final class TimeAggTask {

    private static final String[] DAYS = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};

    private TimeAggTask() {
    }

    static ObjectNode run(Dataset<Row> data, JsonNode params) {
        String timeColumn = Columns.text(params, "timeColumn");
        String unit = Columns.text(params, "unit");
        String valueColumn = params.path("valueColumn").asText("");

        DataType type = Columns.field(data, timeColumn).dataType();
        boolean temporal = type.equals(DataTypes.TimestampType) || type.equals(DataTypes.DateType)
                || type.equals(DataTypes.TimestampNTZType) || type.equals(DataTypes.StringType);
        if (!temporal) {
            throw new IllegalArgumentException("Column \"" + timeColumn + "\" is not a date or time");
        }
        Column time = Io.column(timeColumn).cast("timestamp");
        Column period = switch (unit) {
            case "hour" -> hour(time);
            case "dayOfWeek" -> dayofweek(time);
            case "month" -> date_format(time, "yyyy-MM");
            default -> throw new IllegalArgumentException("Unit must be hour, dayOfWeek or month");
        };

        Column value = lit(null).cast("double");
        if (!valueColumn.isEmpty()) {
            Columns.requireNumeric(data, valueColumn);
            value = Io.column(valueColumn).cast("double");
        }

        List<Row> groups = data.select(period.alias("period"), value.alias("value"))
                .filter(col("period").isNotNull())
                .groupBy("period")
                .agg(count(lit(1)).alias("count"), sum("value"), avg("value"))
                .orderBy("period")
                .collectAsList();
        if (groups.isEmpty()) {
            throw new IllegalArgumentException("Column \"" + timeColumn + "\" has no readable dates");
        }

        Report report = new Report();
        long used = groups.stream().mapToLong(row -> row.getLong(1)).sum();
        report.summary.put("rows used", used);
        report.summary.put("rows dropped (no date)", data.count() - used);
        report.summary.put("groups", groups.size());

        List<String> header = valueColumn.isEmpty()
                ? List.of(unit, "count")
                : List.of(unit, "count", "sum " + valueColumn, "average " + valueColumn);
        ArrayNode rows = report.table("Totals by " + unit, header);
        for (Row group : groups) {
            Object label = unit.equals("dayOfWeek") ? DAYS[group.getInt(0) - 1] : group.get(0);
            if (valueColumn.isEmpty()) {
                Report.addRow(rows, label, group.get(1));
            } else {
                Report.addRow(rows, label, group.get(1), group.get(2), group.get(3));
            }
        }
        report.barChart(0, 0, 1);
        return report.json;
    }
}
