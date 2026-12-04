package hu.tothgergo.expense;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Starts the whole application against a real PostgreSQL and checks the three entry points. */
@Import(TestcontainersConfiguration.class)
// Same properties as the other application tests, so they all share one context and one database.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "expense.import.worker-enabled=false", "expense.import.part-lines=100"})
class SmokeTest {

    @Value("${local.server.port}")
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void servesTheAngularFrontend() throws Exception {
        HttpResponse<String> response = get("/");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("<app-root>");
    }

    @Test
    void angularPagesCanBeOpenedDirectly() throws Exception {
        HttpResponse<String> response = get("/importok");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("<app-root>");
    }

    @Test
    void healthIsUp() throws Exception {
        HttpResponse<String> response = get("/actuator/health");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"UP\"");
    }

    @Test
    void apiRequiresAuthentication() throws Exception {
        HttpResponse<String> response = get("/api/imports");
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate")).isEmpty();
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
