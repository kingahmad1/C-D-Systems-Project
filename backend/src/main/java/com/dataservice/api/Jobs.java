package com.dataservice.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import software.amazon.awssdk.services.glue.GlueClient;
import software.amazon.awssdk.services.glue.model.ConcurrentRunsExceededException;
import software.amazon.awssdk.services.glue.model.JobRun;
import software.amazon.awssdk.services.glue.model.ResourceNumberLimitExceededException;
import software.amazon.awssdk.services.glue.model.WorkerType;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

final class Jobs {

    private static final Set<String> TASKS =
            Set.of("profile", "prepare", "regression", "kmeans", "timeagg", "correlation");
    private static final Set<Integer> WORKERS = Set.of(1, 2, 4, 8);

    private final Store store;
    private final S3Client s3;
    private final S3Presigner presigner;
    private final GlueClient glue;
    private final Datasets datasets;
    private final String bucket;
    private final String table;
    private final String sparkJob;

    Jobs(Store store, S3Client s3, S3Presigner presigner, GlueClient glue, Datasets datasets,
            String bucket, String table, String sparkJob) {
        this.store = store;
        this.s3 = s3;
        this.presigner = presigner;
        this.glue = glue;
        this.datasets = datasets;
        this.bucket = bucket;
        this.table = table;
        this.sparkJob = sparkJob;
    }

    ObjectNode create(JsonNode body) {
        String datasetId = Json.requireText(body, "datasetId");
        String task = Json.requireText(body, "task");
        int workers = body.path("workers").asInt(2);
        JsonNode params = body.has("params") ? body.get("params") : Json.MAPPER.createObjectNode();
        if (!TASKS.contains(task)) {
            throw new ApiException(400, "Unknown task");
        }
        if (!WORKERS.contains(workers)) {
            throw new ApiException(400, "Workers must be 1, 2, 4 or 8");
        }
        if (!params.isObject()) {
            throw new ApiException(400, "params must be an object");
        }

        ObjectNode dataset = datasets.require(datasetId);
        String location = dataset.get("location").asText();
        if (datasets.storedBytes(location) == 0) {
            throw new ApiException(400, "The file has not been uploaded or is empty");
        }

        String id = UUID.randomUUID().toString();
        Map<String, String> arguments = Map.of(
                "--task", task,
                "--datasetId", datasetId,
                "--input", "s3://" + bucket + "/" + location,
                "--format", dataset.get("format").asText(),
                "--output", "s3://" + bucket + "/results/" + id + "/",
                "--params", Base64.getEncoder()
                        .encodeToString(params.toString().getBytes(StandardCharsets.UTF_8)));

        String runId;
        try {
            // One extra worker hosts the Spark driver.
            runId = glue.startJobRun(r -> r.jobName(sparkJob)
                    .workerType(WorkerType.G_1_X)
                    .numberOfWorkers(workers + 1)
                    .arguments(arguments)).jobRunId();
        } catch (ConcurrentRunsExceededException | ResourceNumberLimitExceededException e) {
            throw new ApiException(409, "Too many jobs are running, try again shortly");
        }

        ObjectNode job = Json.MAPPER.createObjectNode()
                .put("id", id)
                .put("jobId", id)
                .put("datasetId", datasetId)
                .put("datasetName", dataset.get("name").asText())
                .put("task", task)
                .put("workers", workers)
                .put("status", "queued")
                .put("createdAt", Instant.now().toString())
                .put("runId", runId);
        job.set("params", params);
        job.putNull("startedAt").putNull("completedAt").putNull("durationSeconds")
                .putNull("taskSeconds").putNull("error");
        store.put(table, job);
        return Json.MAPPER.createObjectNode().put("jobId", id);
    }

    ArrayNode list() {
        ArrayNode result = Json.MAPPER.createArrayNode();
        store.list(table).forEach(job -> result.add(view(refresh(job))));
        return result;
    }

    ObjectNode get(String id) {
        return view(refresh(require(id)));
    }

    ObjectNode result(String id) {
        ObjectNode job = refresh(require(id));
        if (!job.get("status").asText().equals("completed")) {
            throw new ApiException(400, "The job has not completed");
        }
        ObjectNode result = readResult(id);
        ArrayNode downloads = result.putArray("downloads");
        for (JsonNode file : result.path("files")) {
            String name = file.asText();
            String url = presigner.presignGetObject(p -> p
                            .signatureDuration(Duration.ofHours(1))
                            .getObjectRequest(o -> o.bucket(bucket).key("results/" + id + "/" + name)
                                    .responseContentDisposition("attachment")))
                    .url().toString();
            downloads.addObject().put("name", name).put("url", url);
        }
        return result;
    }

    private ObjectNode require(String id) {
        return store.get(table, id).orElseThrow(() -> new ApiException(404, "Job not found"));
    }

    private static ObjectNode view(ObjectNode job) {
        ObjectNode copy = job.deepCopy();
        copy.remove("runId");
        copy.remove("id");
        return copy;
    }

    /** Asks Glue about unfinished jobs and saves what changed. */
    private ObjectNode refresh(ObjectNode job) {
        String status = job.get("status").asText();
        if (status.equals("completed") || status.equals("failed")) {
            return job;
        }

        JobRun run = glue.getJobRun(r -> r.jobName(sparkJob).runId(job.get("runId").asText())).jobRun();
        status = switch (run.jobRunStateAsString()) {
            case "WAITING", "STARTING" -> "queued";
            case "RUNNING", "STOPPING" -> "running";
            case "SUCCEEDED" -> "completed";
            default -> "failed";
        };
        job.put("status", status);
        if (run.startedOn() != null) {
            job.put("startedAt", run.startedOn().toString());
        }
        if (run.completedOn() != null) {
            job.put("completedAt", run.completedOn().toString());
            job.put("durationSeconds", run.executionTime());
        }

        if (status.equals("completed")) {
            publishOutput(job);
        } else if (status.equals("failed")) {
            job.put("error", readableError(run));
        }
        store.put(table, job);
        return job;
    }

    private void publishOutput(ObjectNode job) {
        String id = job.get("jobId").asText();
        ObjectNode result = readResult(id);
        job.set("taskSeconds", result.get("taskSeconds"));

        switch (job.get("task").asText()) {
            case "profile" -> datasets.setColumns(job.get("datasetId").asText(), result.get("columns"));
            case "prepare" -> {
                // The job id doubles as the new dataset id, so a second refresh cannot duplicate it.
                String location = "results/" + id + "/data/";
                datasets.add(id, job.get("datasetName").asText() + " (prepared)", "parquet",
                        location, datasets.storedBytes(location));
            }
            default -> {
            }
        }
    }

    private ObjectNode readResult(String id) {
        return Json.parseObject(s3.getObjectAsBytes(r -> r.bucket(bucket)
                .key("results/" + id + "/result.json")).asUtf8String());
    }

    private static String readableError(JobRun run) {
        if (run.errorMessage() == null) {
            return "The job ended with state " + run.jobRunStateAsString();
        }
        return run.errorMessage().replaceFirst("^Exception in User Class: [\\w.$]+ : ", "");
    }
}
