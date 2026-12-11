package com.dataservice.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

final class Datasets {

    private static final long MAX_UPLOAD_BYTES = 200L * 1024 * 1024;
    private static final Set<String> FORMATS = Set.of("csv", "json", "parquet");

    private final Store store;
    private final S3Client s3;
    private final S3Presigner presigner;
    private final String bucket;
    private final String table;

    Datasets(Store store, S3Client s3, S3Presigner presigner, String bucket, String table) {
        this.store = store;
        this.s3 = s3;
        this.presigner = presigner;
        this.bucket = bucket;
        this.table = table;
    }

    ArrayNode list() {
        ArrayNode result = Json.MAPPER.createArrayNode();
        store.list(table).forEach(item -> {
            item.remove("location");
            result.add(item);
        });
        return result;
    }

    ObjectNode create(JsonNode body) {
        String name = Json.requireText(body, "name");
        String format = Json.requireText(body, "format").toLowerCase();
        long size = body.path("sizeBytes").asLong(0);
        if (!FORMATS.contains(format)) {
            throw new ApiException(400, "Supported formats are CSV, JSON and Parquet");
        }
        if (size <= 0 || size > MAX_UPLOAD_BYTES) {
            throw new ApiException(400, "The file must not be empty or larger than 200 MB");
        }

        String id = UUID.randomUUID().toString();
        String location = "datasets/" + id + "/";
        // A fixed object name, because Spark skips files starting with "_" or ".".
        String key = location + "data." + format;
        // The declared size is part of the signature, so a larger file is rejected by S3.
        String url = presigner.presignPutObject(p -> p
                        .signatureDuration(Duration.ofMinutes(15))
                        .putObjectRequest(o -> o.bucket(bucket).key(key).contentLength(size)))
                .url().toString();

        add(id, name, format, location, size);
        return Json.MAPPER.createObjectNode().put("datasetId", id).put("uploadUrl", url);
    }

    void add(String id, String name, String format, String location, long size) {
        ObjectNode item = Json.MAPPER.createObjectNode()
                .put("id", id)
                .put("name", name)
                .put("format", format)
                .put("sizeBytes", size)
                .put("createdAt", Instant.now().toString())
                .put("location", location);
        item.putArray("columns");
        store.put(table, item);
    }

    ObjectNode require(String id) {
        return store.get(table, id).orElseThrow(() -> new ApiException(404, "Dataset not found"));
    }

    void setColumns(String id, JsonNode columns) {
        store.get(table, id).ifPresent(item -> {
            item.set("columns", columns);
            store.put(table, item);
        });
    }

    long storedBytes(String prefix) {
        return s3.listObjectsV2Paginator(r -> r.bucket(bucket).prefix(prefix))
                .contents().stream().mapToLong(S3Object::size).sum();
    }
}
