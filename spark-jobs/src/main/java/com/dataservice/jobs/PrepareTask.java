package com.dataservice.jobs;

import static org.apache.spark.sql.functions.avg;
import static org.apache.spark.sql.functions.lit;
import static org.apache.spark.sql.functions.percentile_approx;
import static org.apache.spark.sql.functions.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import org.apache.hadoop.fs.FileStatus;
import org.apache.hadoop.fs.Path;
import org.apache.spark.sql.Column;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.types.DataType;
import org.apache.spark.storage.StorageLevel;

final class PrepareTask {

    private PrepareTask() {
    }

    static ObjectNode run(SparkSession spark, Dataset<Row> input, JsonNode params, String output)
            throws IOException {
        JsonNode operations = params.path("operations");
        if (!operations.isArray() || operations.isEmpty()) {
            throw new IllegalArgumentException("Choose at least one operation");
        }

        Dataset<Row> data = input.persist(StorageLevel.MEMORY_AND_DISK());
        long rowsBefore = data.count();
        int columnsBefore = data.columns().length;

        Report report = new Report();
        ArrayNode steps = report.table("Operations", List.of("operation", "rows before", "rows after"));
        long rows = rowsBefore;
        for (JsonNode operation : operations) {
            data = apply(data, operation);
            long after = data.count();
            Report.addRow(steps, describe(operation), rows, after);
            rows = after;
        }
        if (rows == 0) {
            throw new IllegalArgumentException("No rows are left after these operations");
        }

        String location = output + "data/";
        data.write().mode("overwrite").parquet(location);

        report.summary.put("rows before", rowsBefore);
        report.summary.put("rows after", rows);
        report.summary.put("columns before", columnsBefore);
        report.summary.put("columns after", data.columns().length);

        ArrayNode preview = report.table("First 20 prepared rows", Arrays.asList(data.columns()));
        Report.addRows(preview, data.takeAsList(20));

        ArrayNode files = report.json.putArray("files");
        Path path = new Path(location);
        for (FileStatus status : path.getFileSystem(spark.sparkContext().hadoopConfiguration()).listStatus(path)) {
            if (status.getPath().getName().endsWith(".parquet")) {
                files.add("data/" + status.getPath().getName());
            }
        }
        return report.json;
    }

    private static Dataset<Row> apply(Dataset<Row> data, JsonNode operation) {
        return switch (operation.path("op").asText()) {
            case "dropDuplicates" -> data.dropDuplicates();
            case "dropNulls" -> dropNulls(data, Columns.names(operation, "columns"));
            case "fillNulls" -> fillNulls(data, Columns.text(operation, "column"), Columns.text(operation, "value"));
            case "filter" -> filter(data, Columns.text(operation, "column"),
                    Columns.text(operation, "operator"), Columns.text(operation, "value"));
            case "rename" -> rename(data, Columns.text(operation, "from"), Columns.text(operation, "to"));
            default -> throw new IllegalArgumentException("Unknown operation: " + operation.path("op").asText());
        };
    }

    private static Dataset<Row> dropNulls(Dataset<Row> data, List<String> names) {
        List<String> targets = names.isEmpty() ? Arrays.asList(data.columns()) : names;
        for (String name : targets) {
            data = data.filter(Columns.present(data, name));
        }
        return data;
    }

    private static Dataset<Row> fillNulls(Dataset<Row> data, String name, String value) {
        DataType type = Columns.field(data, name).dataType();
        Column replacement;
        if (value.equals("mean") || value.equals("median")) {
            Columns.requireNumeric(data, name);
            Column known = Io.column(name);
            Row statistic = data.filter(Columns.present(data, name))
                    .agg(value.equals("mean") ? avg(known) : percentile_approx(known, lit(0.5), lit(10000)))
                    .first();
            if (statistic.isNullAt(0)) {
                throw new IllegalArgumentException("Column \"" + name + "\" has no values to compute the " + value);
            }
            replacement = lit(statistic.get(0));
        } else if (Columns.isNumeric(data, name)) {
            replacement = lit(number(name, value));
        } else {
            replacement = lit(value).cast(type);
        }
        return data.withColumn(name, when(Columns.present(data, name), Io.column(name)).otherwise(replacement));
    }

    private static Dataset<Row> filter(Dataset<Row> data, String name, String operator, String value) {
        Column column = Io.column(name);
        Column other = Columns.isNumeric(data, name) ? lit(number(name, value)) : lit(value);
        Column condition = switch (operator) {
            case ">" -> column.gt(other);
            case ">=" -> column.geq(other);
            case "<" -> column.lt(other);
            case "<=" -> column.leq(other);
            case "==" -> column.equalTo(other);
            case "!=" -> column.notEqual(other);
            default -> throw new IllegalArgumentException("Unknown operator: " + operator);
        };
        return data.filter(condition);
    }

    private static Dataset<Row> rename(Dataset<Row> data, String from, String to) {
        Columns.field(data, from);
        if (Arrays.asList(data.columns()).contains(to)) {
            throw new IllegalArgumentException("A column named \"" + to + "\" already exists");
        }
        return data.withColumnRenamed(from, to);
    }

    private static double number(String column, String value) {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Column \"" + column + "\" is numeric, but \"" + value + "\" is not");
        }
    }

    private static String describe(JsonNode operation) {
        String op = operation.path("op").asText();
        return switch (op) {
            case "dropNulls" -> op + " " + (operation.path("columns").isEmpty()
                    ? "any column"
                    : String.join(", ", Columns.names(operation, "columns")));
            case "fillNulls" -> op + " " + operation.path("column").asText() + " = " + operation.path("value").asText();
            case "filter" -> op + " " + operation.path("column").asText() + " "
                    + operation.path("operator").asText() + " " + operation.path("value").asText();
            case "rename" -> op + " " + operation.path("from").asText() + " to " + operation.path("to").asText();
            default -> op;
        };
    }
}
