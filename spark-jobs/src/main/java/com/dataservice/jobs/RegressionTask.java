package com.dataservice.jobs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import org.apache.spark.ml.evaluation.RegressionEvaluator;
import org.apache.spark.ml.feature.VectorAssembler;
import org.apache.spark.ml.regression.LinearRegression;
import org.apache.spark.ml.regression.LinearRegressionModel;
import org.apache.spark.sql.Column;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.functions;
import org.apache.spark.storage.StorageLevel;

/** Supervised task: linear regression. */
final class RegressionTask {

    private RegressionTask() {
    }

    static ObjectNode run(Dataset<Row> data, JsonNode params) {
        String target = Columns.text(params, "target");
        List<String> features = Columns.names(params, "features");
        if (features.isEmpty() || features.contains(target)) {
            throw new IllegalArgumentException("Choose features that do not include the target");
        }

        // The target is the last column of the selection, renamed to "label".
        List<String> selected = new ArrayList<>(features);
        selected.add(target);
        String[] inputs = Columns.featureNames(features.size());
        Dataset<Row> prepared = Columns.numericFeatures(data, selected)
                .withColumnRenamed("f" + features.size(), "label");

        Dataset<Row> assembled = new VectorAssembler()
                .setInputCols(inputs)
                .setOutputCol("features")
                .transform(prepared)
                .persist(StorageLevel.MEMORY_AND_DISK());
        long rows = assembled.count();
        if (rows < features.size() + 2) {
            throw new IllegalArgumentException("Not enough complete rows to train a model");
        }

        Dataset<Row>[] split = assembled.randomSplit(new double[] {0.8, 0.2}, 42);
        Dataset<Row> train = split[0];
        Dataset<Row> test = split[1].isEmpty() ? assembled : split[1];

        LinearRegressionModel model = new LinearRegression().fit(train);
        Dataset<Row> predictions = model.transform(test);
        RegressionEvaluator evaluator = new RegressionEvaluator();

        Report report = new Report();
        report.summary.put("rows used", rows);
        report.summary.put("rows dropped (missing values)", data.count() - rows);
        report.summary.put("training rows", train.count());
        report.summary.put("test rows", test.count());
        report.summary.put("RMSE", evaluator.setMetricName("rmse").evaluate(predictions));
        report.summary.put("R2", evaluator.setMetricName("r2").evaluate(predictions));
        report.summary.put("intercept", model.intercept());

        ArrayNode coefficients = report.table("Coefficients", List.of("feature", "coefficient"));
        double[] weights = model.coefficients().toArray();
        for (int i = 0; i < weights.length; i++) {
            Report.addRow(coefficients, features.get(i), weights[i]);
        }

        List<String> header = new ArrayList<>(features);
        header.add("actual " + target);
        header.add("predicted");
        Column[] shown = new Column[inputs.length + 2];
        for (int i = 0; i < inputs.length; i++) {
            shown[i] = functions.col(inputs[i]);
        }
        shown[inputs.length] = functions.col("label");
        shown[inputs.length + 1] = functions.col("prediction");
        Report.addRows(report.table("Sample predictions", header), predictions.select(shown).takeAsList(20));

        report.barChart(0, 0, 1);
        return report.json;
    }
}
