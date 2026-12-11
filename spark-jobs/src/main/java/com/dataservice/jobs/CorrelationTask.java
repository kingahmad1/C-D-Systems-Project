package com.dataservice.jobs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import org.apache.spark.ml.feature.VectorAssembler;
import org.apache.spark.ml.linalg.Matrix;
import org.apache.spark.ml.stat.Correlation;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.storage.StorageLevel;

/** Feature analysis: Pearson correlation between numeric columns. */
final class CorrelationTask {

    private CorrelationTask() {
    }

    static ObjectNode run(Dataset<Row> data, JsonNode params) {
        List<String> columns = Columns.names(params, "columns");
        if (columns.size() < 2) {
            throw new IllegalArgumentException("Choose at least two numeric columns");
        }

        Dataset<Row> assembled = new VectorAssembler()
                .setInputCols(Columns.featureNames(columns.size()))
                .setOutputCol("features")
                .transform(Columns.numericFeatures(data, columns))
                .persist(StorageLevel.MEMORY_AND_DISK());
        long rows = assembled.count();
        if (rows < 2) {
            throw new IllegalArgumentException("Not enough complete rows to compute a correlation");
        }

        Matrix matrix = Correlation.corr(assembled, "features").head().getAs(0);

        Report report = new Report();
        report.summary.put("rows used", rows);
        report.summary.put("rows dropped (missing values)", data.count() - rows);

        List<String> header = new ArrayList<>();
        header.add("column");
        header.addAll(columns);
        ArrayNode table = report.table("Correlation matrix", header);
        for (int i = 0; i < columns.size(); i++) {
            Object[] values = new Object[columns.size() + 1];
            values[0] = columns.get(i);
            for (int j = 0; j < columns.size(); j++) {
                values[j + 1] = matrix.apply(i, j);
            }
            Report.addRow(table, values);
        }
        return report.json;
    }
}
