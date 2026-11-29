package hu.tothgergo.expense.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.core.io.ClassPathResource;

/**
 * Unit tests of the CSV format, without Spring and Docker. Every sample is read and parsed the
 * same way the upload and the worker do it, and compared with samples/manifest.json.
 */
class CsvFormatTest {

    @SuppressWarnings("unchecked")
    static Stream<Arguments> samples() throws IOException {
        Map<String, Object> manifest = JsonParserFactory.getJsonParser().parseMap(
                new ClassPathResource("samples/manifest.json").getContentAsString(StandardCharsets.UTF_8));
        Map<String, Object> files = (Map<String, Object>) manifest.get("files");
        return files.entrySet().stream().map(e -> Arguments.of(e.getKey(),
                ((Map<String, Object>) e.getValue()).get("expected")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("samples")
    @SuppressWarnings("unchecked")
    void sampleMatchesTheManifest(String file, Map<String, Object> expected) throws IOException {
        byte[] content = new ClassPathResource("samples/" + file).getContentAsByteArray();
        List<CsvFileReader.Part> parts = new ArrayList<>();

        if ("FAILED".equals(expected.get("status"))) {
            assertThatThrownBy(() -> CsvFileReader.read(new ByteArrayInputStream(content), 100, parts::add))
                    .isInstanceOfSatisfying(ImportFileException.class,
                            e -> assertThat(e.code().name()).isEqualTo(expected.get("failure")));
            return;
        }

        String header = CsvFileReader.read(new ByteArrayInputStream(content), 100, parts::add);
        CsvFormat.Header h = CsvFormat.parseHeader(header);
        int total = 0;
        List<CsvFormat.Row> rows = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (CsvFileReader.Part part : parts) {
            CsvFormat.ParsedLines parsed = CsvFormat.parseLines(h, part.firstLineNo(), part.lines());
            total += parsed.total();
            rows.addAll(parsed.rows());
            parsed.errors().forEach(e -> errors.add(e.lineNo() + ":" + e.code()));
        }

        assertThat(total).isEqualTo(((Number) expected.get("total_rows")).intValue());
        assertThat(rows).hasSize(((Number) expected.get("imported")).intValue());
        List<String> expectedErrors = ((List<Map<String, Object>>) expected.get("error_lines")).stream()
                .map(e -> e.get("line") + ":" + e.get("code"))
                .toList();
        assertThat(errors).containsExactlyElementsOf(expectedErrors);
        List<String> wanted = new ArrayList<>();
        ((Map<String, Object>) expected.get("monthly_totals")).forEach((month, byCurrency) ->
                ((Map<String, Object>) byCurrency).forEach((currency, v) -> {
                    Map<String, Object> s = (Map<String, Object>) v;
                    wanted.add(month + " " + currency + " " + s.get("count") + " " + s.get("income") + " " + s.get("expense") + " " + s.get("net"));
                }));
        assertThat(monthlyTotals(rows)).containsExactlyInAnyOrderElementsOf(wanted);
    }

    /** One "month currency count income expense net" line per month and currency. */
    private static List<String> monthlyTotals(List<CsvFormat.Row> rows) {
        Map<String, Map<String, BigDecimal[]>> sums = new TreeMap<>();
        for (CsvFormat.Row row : rows) {
            BigDecimal[] s = sums.computeIfAbsent(row.date().toString().substring(0, 7), k -> new TreeMap<>())
                    .computeIfAbsent(row.currency(), k -> new BigDecimal[] {BigDecimal.ZERO, new BigDecimal("0.00"), new BigDecimal("0.00")});
            s[0] = s[0].add(BigDecimal.ONE);
            if (row.amount().signum() > 0) {
                s[1] = s[1].add(row.amount());
            } else {
                s[2] = s[2].add(row.amount());
            }
        }
        List<String> out = new ArrayList<>();
        sums.forEach((month, byCurrency) -> byCurrency.forEach((currency, s) -> out.add(month + " " + currency + " "
                + s[0].intValue() + " " + s[1].toPlainString() + " " + s[2].toPlainString() + " " + s[1].add(s[2]).toPlainString())));
        return out;
    }

    @Test
    void identicalRowsHaveTheSameKeyAcrossFormats() {
        CsvFormat.Header iso = CsvFormat.parseHeader("datum;osszeg;penznem;leiras;partner");
        CsvFormat.Header hu = CsvFormat.parseHeader("Leírás;Összeg;Dátum;Partner;Pénznem");
        CsvFormat.Row a = CsvFormat.parseLines(iso, 2, List.of("2026-03-05;-12345;HUF;LIDL  ARUHAZ;Lidl")).rows().get(0);
        CsvFormat.Row b = CsvFormat.parseLines(hu, 2, List.of("lidl aruhaz;-12 345.00;2026.03.05.;LIDL;huf")).rows().get(0);
        assertThat(a.canonicalKey()).isEqualTo(b.canonicalKey());
    }

    @Test
    void firstFailingRuleWins() {
        CsvFormat.Header h = CsvFormat.parseHeader("datum;osszeg;penznem;leiras;partner");
        CsvFormat.ParsedLines parsed = CsvFormat.parseLines(h, 2, List.of(
                "2026-13-01;abc;XX;;",       // date is checked before amount, currency and description
                "2026-01-01;abc;XX;;",       // then the amount
                "2026-01-01;-1;HUF;;",       // then the description
                "2026-01-01;-1;HUF;ok;extra;" // field count before anything else
        ));
        assertThat(parsed.errors()).extracting(CsvFormat.LineError::code).containsExactly(
                CsvFormat.RowError.DATE_INVALID, CsvFormat.RowError.AMOUNT_INVALID,
                CsvFormat.RowError.DESCRIPTION_MISSING, CsvFormat.RowError.FIELD_COUNT);
    }

    @Test
    void headerOnlyFileIsValidAndEmptyFileIsRejected() {
        List<CsvFileReader.Part> parts = new ArrayList<>();
        CsvFileReader.read(new ByteArrayInputStream("datum;osszeg;penznem;leiras;partner\n".getBytes(StandardCharsets.UTF_8)), 100, parts::add);
        assertThat(parts).isEmpty();
        assertThatThrownBy(() -> CsvFileReader.read(new ByteArrayInputStream("  \n\n".getBytes(StandardCharsets.UTF_8)), 100, parts::add))
                .isInstanceOfSatisfying(ImportFileException.class, e -> assertThat(e.code()).isEqualTo(ImportFileException.Code.EMPTY_FILE));
    }
}
