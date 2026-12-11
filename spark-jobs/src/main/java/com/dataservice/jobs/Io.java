package com.dataservice.jobs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.apache.hadoop.fs.FileStatus;
import org.apache.hadoop.fs.FileSystem;
import org.apache.hadoop.fs.Path;
import org.apache.spark.sql.Column;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.functions;

final class Io {

    private Io() {
    }

    static Dataset<Row> read(SparkSession spark, String input, String format) throws IOException {
        Dataset<Row> data;
        boolean empty;
        try {
            data = load(spark, input, format);
            empty = data.columns().length == 0 || data.isEmpty();
        } catch (Exception e) {
            // Spark is written in Scala and throws checked exceptions without declaring them.
            throw new IllegalArgumentException("Could not read the file as " + format.toUpperCase()
                    + ". It may be damaged or in a different format.", e);
        }
        if (empty) {
            throw new IllegalArgumentException("The dataset is empty or could not be parsed");
        }
        return data;
    }

    private static Dataset<Row> load(SparkSession spark, String input, String format) throws IOException {
        return switch (format) {
            case "csv" -> spark.read()
                    .option("header", "true")
                    .option("inferSchema", "true")
                    .option("escape", "\"")
                    .csv(input);
            case "json" -> spark.read()
                    .option("multiLine", startsWithArray(spark, input))
                    .json(input);
            case "parquet" -> spark.read().parquet(input);
            default -> throw new IllegalArgumentException("Unsupported format: " + format);
        };
    }

    static Column column(String name) {
        return functions.col("`" + name.replace("`", "``") + "`");
    }

    static long sizeInBytes(SparkSession spark, String location) throws IOException {
        Path path = new Path(location);
        return fileSystem(spark, path).getContentSummary(path).getLength();
    }

    static void addValue(ArrayNode row, Object value) {
        if (value == null) {
            row.addNull();
        } else if (value instanceof Integer || value instanceof Long
                || value instanceof Short || value instanceof Byte) {
            row.add(((Number) value).longValue());
        } else if (value instanceof BigDecimal decimal) {
            row.add(decimal);
        } else if (value instanceof Number number && Double.isFinite(number.doubleValue())) {
            row.add(number.doubleValue());
        } else {
            row.add(value.toString());
        }
    }

    static void writeText(SparkSession spark, String location, String content) throws IOException {
        Path path = new Path(location);
        try (OutputStream out = fileSystem(spark, path).create(path, true)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    static void writeCsv(SparkSession spark, String location, JsonNode table) throws IOException {
        StringBuilder csv = new StringBuilder();
        appendLine(csv, table.get("columns"));
        table.get("rows").forEach(row -> appendLine(csv, row));
        writeText(spark, location, csv.toString());
    }

    private static void appendLine(StringBuilder csv, JsonNode values) {
        List<String> cells = new ArrayList<>();
        values.forEach(value -> {
            String text = value.isNull() ? "" : value.asText();
            if (text.contains(",") || text.contains("\"") || text.contains("\n")) {
                text = "\"" + text.replace("\"", "\"\"") + "\"";
            }
            cells.add(text);
        });
        csv.append(String.join(",", cells)).append('\n');
    }

    private static boolean startsWithArray(SparkSession spark, String location) throws IOException {
        Path path = new Path(location);
        FileSystem fs = fileSystem(spark, path);
        for (FileStatus status : fs.listStatus(path)) {
            if (!status.isFile() || status.getLen() == 0) {
                continue;
            }
            try (InputStream in = fs.open(status.getPath())) {
                int next = in.read();
                // Skip whitespace and a UTF-8 byte order mark.
                while (next != -1 && (Character.isWhitespace(next) || next >= 0x80)) {
                    next = in.read();
                }
                return next == '[';
            }
        }
        return false;
    }

    private static FileSystem fileSystem(SparkSession spark, Path path) throws IOException {
        return path.getFileSystem(spark.sparkContext().hadoopConfiguration());
    }
}
