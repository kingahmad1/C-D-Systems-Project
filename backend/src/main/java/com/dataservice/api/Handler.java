package com.dataservice.api;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPResponse;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.glue.GlueClient;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

public class Handler implements RequestHandler<APIGatewayV2HTTPEvent, APIGatewayV2HTTPResponse> {

    private static final Pattern JOB_PATH = Pattern.compile("/jobs/([A-Za-z0-9-]+)(/result)?");

    private final String passcode;
    private final Datasets datasets;
    private final Jobs jobs;

    public Handler() {
        passcode = System.getenv("PASSCODE");
        String bucket = System.getenv("BUCKET");
        Store store = new Store(DynamoDbClient.builder()
                .httpClientBuilder(UrlConnectionHttpClient.builder()).build());
        S3Client s3 = S3Client.builder().httpClientBuilder(UrlConnectionHttpClient.builder()).build();
        S3Presigner presigner = S3Presigner.create();
        GlueClient glue = GlueClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder()).build();

        datasets = new Datasets(store, s3, presigner, bucket, System.getenv("DATASETS_TABLE"));
        jobs = new Jobs(store, s3, presigner, glue, datasets, bucket,
                System.getenv("JOBS_TABLE"), System.getenv("SPARK_JOB"));
    }

    @Override
    public APIGatewayV2HTTPResponse handleRequest(APIGatewayV2HTTPEvent event, Context context) {
        String method = event.getRequestContext().getHttp().getMethod();
        if (method.equals("OPTIONS")) {
            return respond(204, null);
        }
        try {
            checkPasscode(event.getHeaders());
            return respond(200, route(method, event.getRawPath(), event));
        } catch (ApiException e) {
            return respond(e.status, Json.error(e.getMessage()));
        } catch (RuntimeException e) {
            context.getLogger().log("Request failed: " + e);
            return respond(500, Json.error("Internal error"));
        }
    }

    private JsonNode route(String method, String path, APIGatewayV2HTTPEvent event) {
        boolean get = method.equals("GET");
        boolean post = method.equals("POST");

        if (path.equals("/datasets")) {
            if (get) {
                return datasets.list();
            }
            if (post) {
                return datasets.create(body(event));
            }
        }
        if (path.equals("/jobs")) {
            if (get) {
                return jobs.list();
            }
            if (post) {
                return jobs.create(body(event));
            }
        }
        Matcher job = JOB_PATH.matcher(path);
        if (get && job.matches()) {
            return job.group(2) == null ? jobs.get(job.group(1)) : jobs.result(job.group(1));
        }
        throw new ApiException(404, "Not found");
    }

    private void checkPasscode(Map<String, String> headers) {
        String given = headers == null ? null : headers.get("x-passcode");
        if (passcode == null || passcode.isEmpty() || given == null || !MessageDigest.isEqual(
                passcode.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8))) {
            throw new ApiException(401, "Wrong passcode");
        }
    }

    private static JsonNode body(APIGatewayV2HTTPEvent event) {
        String body = event.getBody();
        if (body != null && event.getIsBase64Encoded()) {
            body = new String(Base64.getDecoder().decode(body), StandardCharsets.UTF_8);
        }
        return Json.parseObject(body);
    }

    private static APIGatewayV2HTTPResponse respond(int status, JsonNode body) {
        return APIGatewayV2HTTPResponse.builder()
                .withStatusCode(status)
                .withHeaders(Map.of("content-type", "application/json"))
                .withBody(body == null ? "" : body.toString())
                .build();
    }
}
