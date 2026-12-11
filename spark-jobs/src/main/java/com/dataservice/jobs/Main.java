package com.dataservice.jobs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;

public class Main {

    public static void main(String[] args) throws IOException {
        Map<String, String> options = parse(args);
        String task = required(options, "task");
        String input = required(options, "input");
        String format = required(options, "format");
        String output = required(options, "output");
        if (!output.endsWith("/")) {
            output = output + "/";
        }

        JsonNode params = new ObjectMapper().createObjectNode();
        if (options.containsKey("params")) {
            byte[] decoded = Base64.getDecoder().decode(options.get("params"));
            params = new ObjectMapper().readTree(new String(decoded, StandardCharsets.UTF_8));
        }

        SparkSession spark = SparkSession.builder().getOrCreate();
        long start = System.nanoTime();

        Dataset<Row> data = Io.read(spark, input, format);
        if (params.hasNonNull("partitions")) {
            data = data.repartition(params.get("partitions").asInt());
        }

        ObjectNode result = switch (task) {
            case "profile" -> ProfileTask.run(spark, data, input);
            case "prepare" -> PrepareTask.run(spark, data, params, output);
            case "regression" -> RegressionTask.run(data, params);
            case "kmeans" -> KMeansTask.run(data, params);
            case "timeagg" -> TimeAggTask.run(data, params);
            case "correlation" -> CorrelationTask.run(data, params);
            default -> throw new IllegalArgumentException("Unknown task: " + task);
        };

        if (!result.has("files")) {
            Io.writeCsv(spark, output + "data.csv", result.get("tables").get(0));
            result.putArray("files").add("data.csv");
        }

        result.put("task", task);
        result.put("datasetId", options.getOrDefault("datasetId", ""));
        result.put("taskSeconds", (System.nanoTime() - start) / 1_000_000_000.0);
        Io.writeText(spark, output + "result.json", result.toString());
    }

    // Glue adds its own arguments, so unknown keys are kept and ignored.
    private static Map<String, String> parse(String[] args) {
        Map<String, String> options = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i++) {
            if (args[i].startsWith("--")) {
                options.put(args[i].substring(2), args[i + 1]);
                i++;
            }
        }
        return options;
    }

    private static String required(Map<String, String> options, String name) {
        String value = options.get(name);
        if (value == null) {
            throw new IllegalArgumentException("Missing argument --" + name);
        }
        return value;
    }
}
