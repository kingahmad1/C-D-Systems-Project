package com.dataservice.jobs;

import static org.apache.spark.sql.functions.avg;
import static org.apache.spark.sql.functions.count;
import static org.apache.spark.sql.functions.lit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import org.apache.spark.ml.clustering.KMeans;
import org.apache.spark.ml.clustering.KMeansModel;
import org.apache.spark.ml.evaluation.ClusteringEvaluator;
import org.apache.spark.ml.feature.StandardScaler;
import org.apache.spark.ml.feature.VectorAssembler;
import org.apache.spark.sql.Column;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.storage.StorageLevel;

/** Unsupervised task: K-Means clustering on standardised features. */
final class KMeansTask {

    private KMeansTask() {
    }

    static ObjectNode run(Dataset<Row> data, JsonNode params) {
        List<String> features = Columns.names(params, "features");
        int k = params.path("k").asInt(3);
        if (features.isEmpty()) {
            throw new IllegalArgumentException("Choose at least one numeric column");
        }
        if (k < 2 || k > 10) {
            throw new IllegalArgumentException("k must be between 2 and 10");
        }

        String[] inputs = Columns.featureNames(features.size());
        Dataset<Row> assembled = new VectorAssembler()
                .setInputCols(inputs)
                .setOutputCol("raw")
                .transform(Columns.numericFeatures(data, features));
        Dataset<Row> scaled = new StandardScaler()
                .setInputCol("raw")
                .setOutputCol("features")
                .setWithMean(true)
                .setWithStd(true)
                .fit(assembled)
                .transform(assembled)
                .persist(StorageLevel.MEMORY_AND_DISK());
        long rows = scaled.count();
        if (rows < k) {
            throw new IllegalArgumentException("There are fewer complete rows than clusters");
        }

        KMeansModel model = new KMeans().setK(k).setSeed(42L).fit(scaled);
        Dataset<Row> predictions = model.transform(scaled);

        Report report = new Report();
        report.summary.put("rows used", rows);
        report.summary.put("rows dropped (missing values)", data.count() - rows);
        report.summary.put("k", k);
        report.summary.put("silhouette", new ClusteringEvaluator().evaluate(predictions));
        report.summary.put("training cost", model.summary().trainingCost());

        // Averages are reported in the original units, which are easier to read than scaled centres.
        List<String> header = new ArrayList<>(List.of("cluster", "size"));
        features.forEach(name -> header.add("average " + name));
        Column[] averages = new Column[inputs.length];
        for (int i = 0; i < inputs.length; i++) {
            averages[i] = avg(inputs[i]);
        }
        ArrayNode clusters = report.table("Clusters", header);
        Report.addRows(clusters, predictions.groupBy("prediction")
                .agg(count(lit(1)), averages)
                .orderBy("prediction")
                .collectAsList());

        report.barChart(0, 0, 1);
        return report.json;
    }
}
