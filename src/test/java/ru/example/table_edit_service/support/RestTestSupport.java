package ru.example.table_edit_service.support;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** HTTP-клиент для тестов на реальном порту. */
public final class RestTestSupport {
    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = JsonMapper.builder().build();
    private final String baseUrl;

    public RestTestSupport(String baseUrl) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    public record Response(int status, JsonNode body) {}

    public Response get(String path, String token) {
        return send("GET", path, token, null);
    }

    public Response post(String path, String token, Object body) {
        return send("POST", path, token, json.writeValueAsString(body));
    }

    public Response me(String token) {
        return get("/api/me", token);
    }

    /** Создаёт таблицу через REST. */
    public JsonNode createTable(String token, int rows, List<String> columns) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", "Test table");
        request.put("rows", rows);
        request.put("columns", columns);
        Response response = post("/api/tables", token, request);
        if (response.status() != 201) {
            throw new AssertionError("POST /api/tables вернул " + response.status() + ": " + response.body());
        }
        return response.body();
    }

    public JsonNode snapshot(String token, String tableId) {
        Response response = get("/api/tables/" + tableId, token);
        if (response.status() != 200) {
            throw new AssertionError("GET /api/tables/" + tableId + " вернул " + response.status());
        }
        return response.body();
    }

    private Response send(String method, String path, String token, String body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(java.time.Duration.ofSeconds(10));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        try {
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            String payload = response.body();
            JsonNode parsed = payload == null || payload.isBlank() ? null : json.readTree(payload);
            return new Response(response.statusCode(), parsed);
        } catch (IOException e) {
            throw new IllegalStateException("HTTP " + method + " " + path + " не выполнен", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("HTTP " + method + " " + path + " прерван", e);
        }
    }
}
