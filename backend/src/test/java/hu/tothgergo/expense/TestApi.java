package hu.tothgergo.expense;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.json.JsonParser;
import org.springframework.boot.json.JsonParserFactory;

/** A tiny HTTP client for the tests: HTTP Basic, JSON and multipart upload, no extra libraries. */
final class TestApi {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonParser JSON = JsonParserFactory.getJsonParser();

    record Response(int status, String body) {
        Map<String, Object> json() {
            return JSON.parseMap(body);
        }

        List<Object> jsonList() {
            return JSON.parseList(body);
        }
    }

    private final int port;
    private final String authorization;

    private TestApi(int port, String authorization) {
        this.port = port;
        this.authorization = authorization;
    }

    static TestApi anonymous(int port) {
        return new TestApi(port, null);
    }

    /** Registers a new user with a random name; every test starts with an empty account. */
    static TestApi newUser(int port) {
        String username = "user-" + UUID.randomUUID().toString().substring(0, 12);
        String password = "test-" + UUID.randomUUID();
        Response response = anonymous(port).post("/api/auth/register",
                "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}");
        if (response.status() != 201) {
            throw new IllegalStateException("registration failed: " + response);
        }
        String token = Base64.getEncoder().encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
        return new TestApi(port, "Basic " + token);
    }

    Response get(String path) {
        return send(request(path).GET());
    }

    Response post(String path, String json) {
        return send(request(path).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json)));
    }

    Response patch(String path, String json) {
        return send(request(path).header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(json)));
    }

    Response delete(String path) {
        return send(request(path).DELETE());
    }

    Response upload(String fileName, byte[] content) {
        String boundary = "----test" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n"
                + "Content-Type: text/csv\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.writeBytes(content);
        body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return send(request("/api/imports")
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())));
    }

    private HttpRequest.Builder request(String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        return authorization == null ? builder : builder.header("Authorization", authorization);
    }

    private static Response send(HttpRequest.Builder builder) {
        try {
            HttpResponse<String> response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), response.body());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static int intOf(Map<String, Object> map, String key) {
        return ((Number) map.get(key)).intValue();
    }
}
