package com.dataservice.api;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

final class Store {

    private final DynamoDbClient db;

    Store(DynamoDbClient db) {
        this.db = db;
    }

    void put(String table, ObjectNode item) {
        db.putItem(r -> r.tableName(table).item(Map.of(
                "id", AttributeValue.fromS(item.get("id").asText()),
                "doc", AttributeValue.fromS(item.toString()))));
    }

    Optional<ObjectNode> get(String table, String id) {
        Map<String, AttributeValue> item = db.getItem(r -> r.tableName(table)
                .key(Map.of("id", AttributeValue.fromS(id)))
                .consistentRead(true)).item();
        return item == null || item.isEmpty()
                ? Optional.empty()
                : Optional.of(Json.parseObject(item.get("doc").s()));
    }

    /** Newest first. */
    List<ObjectNode> list(String table) {
        List<ObjectNode> items = new ArrayList<>();
        db.scanPaginator(r -> r.tableName(table)).items()
                .forEach(item -> items.add(Json.parseObject(item.get("doc").s())));
        items.sort(Comparator.comparing((ObjectNode item) -> item.path("createdAt").asText()).reversed());
        return items;
    }
}
