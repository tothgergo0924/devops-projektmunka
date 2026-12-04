package hu.tothgergo.expense;

import static hu.tothgergo.expense.TestApi.intOf;
import static org.assertj.core.api.Assertions.assertThat;

import hu.tothgergo.expense.importing.ImportWorker;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * The whole application with a real PostgreSQL, used through its REST API. Every sample file and
 * every multi-upload scenario of samples/manifest.json must give exactly the expected result.
 * The worker is driven by the test (not by the scheduler), so the results are deterministic.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "expense.import.worker-enabled=false", "expense.import.part-lines=100"})
class ImportApiTest {

    @Value("${local.server.port}")
    int port;

    @Autowired
    ImportWorker worker;

    @Autowired
    MeterRegistry metrics;

    static Stream<Arguments> sampleFiles() {
        return Samples.files().entrySet().stream().map(e -> Arguments.of(e.getKey(), e.getValue()));
    }

    static Stream<Arguments> scenarios() {
        return Samples.scenarios().stream().map(s -> Arguments.of(s.get("name"), s.get("steps")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("sampleFiles")
    @SuppressWarnings("unchecked")
    void everySampleGivesTheExpectedResult(String file, Map<String, Object> expected) {
        TestApi api = TestApi.newUser(port);
        TestApi.Response upload = api.upload(file, Samples.bytes(file));

        if ("FAILED".equals(expected.get("status"))) {
            assertThat(upload.status()).isEqualTo(422);
            assertThat(upload.json().get("code")).isEqualTo(expected.get("failure"));
            return;
        }
        assertThat(upload.status()).isEqualTo(202);
        Map<String, Object> job = processAndGet(api, upload);

        assertCounts(job, expected);
        List<String> errors = api.get("/api/imports/" + job.get("id") + "/errors").jsonList().stream()
                .map(e -> (Map<String, Object>) e)
                .map(e -> e.get("line") + ":" + e.get("code"))
                .toList();
        List<String> expectedErrors = ((List<Map<String, Object>>) expected.get("error_lines")).stream()
                .map(e -> e.get("line") + ":" + e.get("code"))
                .toList();
        assertThat(errors).containsExactlyElementsOf(expectedErrors);

        Map<String, Object> months = (Map<String, Object>) expected.get("monthly_totals");
        for (Map.Entry<String, Object> month : months.entrySet()) {
            Map<String, Object> summary = api.get("/api/summary?month=" + month.getKey()).json();
            List<String> actual = ((List<Object>) summary.get("totals")).stream()
                    .map(t -> (Map<String, Object>) t)
                    .map(t -> t.get("currency") + " " + t.get("count") + " " + t.get("income") + " " + t.get("expense") + " " + t.get("net"))
                    .sorted()
                    .toList();
            List<String> wanted = ((Map<String, Object>) month.getValue()).entrySet().stream()
                    .map(e -> {
                        Map<String, Object> t = (Map<String, Object>) e.getValue();
                        return e.getKey() + " " + t.get("count") + " " + t.get("income") + " " + t.get("expense") + " " + t.get("net");
                    })
                    .sorted()
                    .toList();
            assertThat(actual).as("summary of %s", month.getKey()).isEqualTo(wanted);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("scenarios")
    @SuppressWarnings("unchecked")
    void everyScenarioGivesTheExpectedResult(String name, List<Map<String, Object>> steps) {
        Map<String, TestApi> users = new HashMap<>();
        for (Map<String, Object> step : steps) {
            TestApi api = users.computeIfAbsent((String) step.get("user"), u -> TestApi.newUser(port));
            String file = (String) step.get("file");
            Map<String, Object> job = processAndGet(api, api.upload(file, Samples.bytes(file)));
            assertCounts(job, (Map<String, Object>) step.get("expected"));
        }
    }

    @Test
    void aFinishedImportIsMeasuredForTheSlo() {
        long before = smallImportsMeasured();
        TestApi api = TestApi.newUser(port);
        processAndGet(api, api.upload("01-minimal.csv", Samples.bytes("01-minimal.csv")));
        assertThat(smallImportsMeasured()).isEqualTo(before + 1);
    }

    private long smallImportsMeasured() {
        return metrics.find("expense.import.duration").tag("size", "small").timers().stream()
                .mapToLong(Timer::count).sum();
    }

    @Test
    @SuppressWarnings("unchecked")
    void rulesCategorizeAndAManualCategoryIsKept() {
        TestApi api = TestApi.newUser(port);
        processAndGet(api, api.upload("01-minimal.csv", Samples.bytes("01-minimal.csv")));
        long food = number(api.post("/api/categories", "{\"name\":\"Élelmiszer\"}").json().get("id"));
        long fun = number(api.post("/api/categories", "{\"name\":\"Szórakozás\"}").json().get("id"));

        assertThat(api.post("/api/rules", "{\"keyword\":\"lidl\",\"categoryId\":" + food + "}").status()).isEqualTo(201);
        assertThat(categoryOf(api, "LIDL ARUHAZ 0012 BUDAPEST")).isEqualTo("Élelmiszer");

        long netflix = transactions(api).stream()
                .filter(t -> "NETFLIX.COM".equals(t.get("description")))
                .map(t -> number(t.get("id")))
                .findFirst().orElseThrow();
        assertThat(api.patch("/api/transactions/" + netflix, "{\"categoryId\":" + fun + "}").status()).isEqualTo(200);
        // A new rule would put Netflix into "Élelmiszer", but the manual choice wins.
        api.post("/api/rules", "{\"keyword\":\"netflix\",\"categoryId\":" + food + "}");
        assertThat(categoryOf(api, "NETFLIX.COM")).isEqualTo("Szórakozás");

        Map<String, Object> summary = api.get("/api/summary?month=2024-11").json();
        assertThat((List<Object>) summary.get("categories")).anySatisfy(c -> {
            Map<String, Object> category = (Map<String, Object>) c;
            assertThat(category.get("category")).isEqualTo("Élelmiszer");
            assertThat(category.get("total")).isEqualTo("-4590.00");
        });
    }

    @Test
    void usersCannotSeeEachOthersData() {
        TestApi anna = TestApi.newUser(port);
        TestApi bela = TestApi.newUser(port);
        Object jobId = anna.upload("01-minimal.csv", Samples.bytes("01-minimal.csv")).json().get("id");
        worker.processAvailableJobs("test-worker");

        assertThat(bela.get("/api/imports/" + jobId).status()).isEqualTo(404);
        assertThat(bela.get("/api/imports/" + jobId + "/errors").status()).isEqualTo(404);
        assertThat(bela.get("/api/transactions?month=2024-11").jsonList()).isEmpty();
    }

    @Test
    void registrationIsValidated() {
        TestApi anonymous = TestApi.anonymous(port);
        assertThat(anonymous.post("/api/auth/register", "{\"username\":\"x\",\"password\":\"short\"}").status()).isEqualTo(400);
        assertThat(anonymous.post("/api/auth/register", "{\"username\":\"same-name\",\"password\":\"long-enough-1\"}").status()).isEqualTo(201);
        assertThat(anonymous.post("/api/auth/register", "{\"username\":\"same-name\",\"password\":\"long-enough-2\"}").status()).isEqualTo(409);
    }

    private Map<String, Object> processAndGet(TestApi api, TestApi.Response upload) {
        assertThat(upload.status()).as(upload.body()).isEqualTo(202);
        worker.processAvailableJobs("test-worker");
        return api.get("/api/imports/" + upload.json().get("id")).json();
    }

    private static void assertCounts(Map<String, Object> job, Map<String, Object> expected) {
        assertThat(job.get("status")).isEqualTo(expected.get("status"));
        assertThat(intOf(job, "totalRows")).isEqualTo(intOf(expected, "total_rows"));
        assertThat(intOf(job, "importedRows")).isEqualTo(intOf(expected, "imported"));
        assertThat(intOf(job, "duplicateRows")).isEqualTo(intOf(expected, "duplicates"));
        assertThat(intOf(job, "errorRows")).isEqualTo(intOf(expected, "errors"));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> transactions(TestApi api) {
        return api.get("/api/transactions?month=2024-11").jsonList().stream().map(t -> (Map<String, Object>) t).toList();
    }

    private static Object categoryOf(TestApi api, String description) {
        return transactions(api).stream()
                .filter(t -> description.equals(t.get("description")))
                .map(t -> t.get("categoryName"))
                .findFirst().orElseThrow();
    }

    private static long number(Object value) {
        return ((Number) value).longValue();
    }
}
