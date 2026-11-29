package hu.tothgergo.expense;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.core.io.ClassPathResource;

/**
 * The CSV samples of the repository's samples/ folder and their expected results
 * (samples/manifest.json). The Maven build copies them onto the test classpath unchanged.
 */
final class Samples {

    private static final Map<String, Object> MANIFEST = JsonParserFactory.getJsonParser().parseMap(
            new String(bytes("manifest.json"), StandardCharsets.UTF_8));

    private Samples() {}

    static byte[] bytes(String name) {
        try {
            return new ClassPathResource("samples/" + name).getContentAsByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** File name → expected result (for an import into an empty account). */
    @SuppressWarnings("unchecked")
    static Map<String, Map<String, Object>> files() {
        Map<String, Object> files = (Map<String, Object>) MANIFEST.get("files");
        return files.entrySet().stream().collect(java.util.stream.Collectors.toMap(
                Map.Entry::getKey,
                e -> (Map<String, Object>) ((Map<String, Object>) e.getValue()).get("expected"),
                (a, b) -> a,
                java.util.LinkedHashMap::new));
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> scenarios() {
        return (List<Map<String, Object>>) MANIFEST.get("scenarios");
    }
}
