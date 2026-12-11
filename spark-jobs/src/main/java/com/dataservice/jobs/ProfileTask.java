package com.dataservice.jobs;

import static org.apache.spark.sql.functions.approx_count_distinct;
import static org.apache.spark.sql.functions.avg;
import static org.apache.spark.sql.functions.count;
import static org.apache.spark.sql.functions.isnan;
import static org.apache.spark.sql.functions.lit;
import static org.apache.spark.sql.functions.max;
import static org.apache.spark.sql.functions.min;
import static org.apache.spark.sql.functions.percentile_approx;
import static org.apache.spark.sql.functions.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.spark.sql.Column;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.types.ArrayType;
import org.apache.spark.sql.types.DataType;
import org.apache.spark.sql.types.DataTypes;
import org.apache.spark.sql.types.MapType;
import org.apache.spark.sql.types.NumericType;
import org.apache.spark.sql.types.StructField;
import org.apache.spark.sql.types.StructType;

final class ProfileTask {

    private static final int METRICS_PER_COLUMN = 6;

    private ProfileTask() {
    }

    static ObjectNode run(SparkSession spark, Dataset<Row> data, String input) throws IOException {
        StructField[] fields = data.schema().fields();

        // All measures are collected in one pass over the data.
        List<Column> aggregates = new ArrayList<>();
        for (StructField field : fields) {
            DataType type = field.dataType();
            Column value = Io.column(field.name());
            Column missing = value.isNull();
            if (type.equals(DataTypes.DoubleType) || type.equals(DataTypes.FloatType)) {
                missing = missing.or(isnan(value));
                value = when(isnan(value), lit(null)).otherwise(value);
            }
            boolean simple = !(type instanceof StructType || type instanceof ArrayType || type instanceof MapType);
            boolean numeric = type instanceof NumericType;
            Column none = lit(null);

            aggregates.add(count(when(missing, 1)));
            aggregates.add(simple ? approx_count_distinct(value) : max(none));
            aggregates.add(simple ? min(value) : max(none));
            aggregates.add(simple ? max(value) : max(none));
            aggregates.add(numeric ? avg(value) : max(none));
            aggregates.add(numeric ? percentile_approx(value, lit(0.5), lit(10000)) : max(none));
        }
        for (int i = 0; i < aggregates.size(); i++) {
            aggregates.set(i, aggregates.get(i).alias("m" + i));
        }

        Row stats = data.agg(count(lit(1)).alias("rows"), aggregates.toArray(new Column[0])).first();
        long rows = stats.getLong(0);

        ObjectMapper mapper = new ObjectMapper();
        ObjectNode result = mapper.createObjectNode();
        ObjectNode summary = result.putObject("summary");
        ObjectNode table = result.putArray("tables").addObject();
        table.put("title", "Column measures");
        ArrayNode header = table.putArray("columns");
        List.of("column", "type", "missing", "missing %", "distinct (approx)", "min", "max", "mean",
                "median (approx)").forEach(header::add);
        ArrayNode tableRows = table.putArray("rows");
        ArrayNode columns = result.putArray("columns");

        long missingCells = 0;
        for (int i = 0; i < fields.length; i++) {
            int base = 1 + i * METRICS_PER_COLUMN;
            long missing = stats.getLong(base);
            missingCells += missing;

            String type = fields[i].dataType().simpleString();
            ArrayNode row = tableRows.addArray();
            row.add(fields[i].name());
            row.add(type);
            row.add(missing);
            row.add(Math.round(missing * 10000.0 / rows) / 100.0);
            for (int metric = 1; metric < METRICS_PER_COLUMN; metric++) {
                Io.addValue(row, stats.get(base + metric));
            }
            columns.addObject().put("name", fields[i].name()).put("type", type);
        }

        summary.put("rows", rows);
        summary.put("columns", fields.length);
        summary.put("sizeBytes", Io.sizeInBytes(spark, input));
        summary.put("missingCells", missingCells);
        result.putObject("chart").put("type", "bar").put("table", 0).put("x", 0).put("y", 2);
        return result;
    }
}
