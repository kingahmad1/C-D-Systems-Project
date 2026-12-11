package com.dataservice.jobs;

import static org.apache.spark.sql.functions.isnan;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.apache.spark.sql.Column;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.types.DataType;
import org.apache.spark.sql.types.DataTypes;
import org.apache.spark.sql.types.NumericType;
import org.apache.spark.sql.types.StructField;

/** Column checks shared by the tasks. */
final class Columns {

    private Columns() {
    }

    static StructField field(Dataset<Row> data, String name) {
        return Arrays.stream(data.schema().fields())
                .filter(field -> field.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Column not found: " + name));
    }

    static boolean isNumeric(Dataset<Row> data, String name) {
        return field(data, name).dataType() instanceof NumericType;
    }

    static void requireNumeric(Dataset<Row> data, String name) {
        if (!isNumeric(data, name)) {
            throw new IllegalArgumentException("Column \"" + name + "\" is not numeric");
        }
    }

    static Column present(Dataset<Row> data, String name) {
        DataType type = field(data, name).dataType();
        Column value = Io.column(name);
        Column present = value.isNotNull();
        if (type.equals(DataTypes.DoubleType) || type.equals(DataTypes.FloatType)) {
            present = present.and(isnan(value).unary_$bang());
        }
        return present;
    }

    static String text(JsonNode params, String name) {
        JsonNode value = params.get(name);
        if (value == null || value.asText().isBlank()) {
            throw new IllegalArgumentException("Missing parameter: " + name);
        }
        return value.asText();
    }

    static List<String> names(JsonNode params, String name) {
        List<String> names = new ArrayList<>();
        params.path(name).forEach(value -> names.add(value.asText()));
        return names;
    }

    /** Numeric columns as doubles named f0, f1, ... without rows that miss a value. */
    static Dataset<Row> numericFeatures(Dataset<Row> data, List<String> names) {
        Column[] selected = new Column[names.size()];
        Column complete = null;
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            requireNumeric(data, name);
            selected[i] = Io.column(name).cast("double").alias("f" + i);
            complete = complete == null ? present(data, name) : complete.and(present(data, name));
        }
        return data.filter(complete).select(selected);
    }

    static String[] featureNames(int count) {
        String[] names = new String[count];
        for (int i = 0; i < count; i++) {
            names[i] = "f" + i;
        }
        return names;
    }
}
