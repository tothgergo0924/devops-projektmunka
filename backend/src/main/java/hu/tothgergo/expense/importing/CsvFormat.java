package hu.tothgergo.expense.importing;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The import CSV format as specified in docs/csv-formatum.md: header, field splitting and row
 * validation. Pure functions without Spring, so they are easy to unit test.
 */
public final class CsvFormat {

    /** Row-level error codes, in the order the rules are checked. */
    public enum RowError {
        ROW_MALFORMED, FIELD_COUNT, DATE_INVALID, AMOUNT_INVALID, AMOUNT_OUT_OF_RANGE,
        CURRENCY_INVALID, DESCRIPTION_MISSING, DESCRIPTION_TOO_LONG, PARTNER_TOO_LONG
    }

    /** Positions of the required columns in the header. */
    public record Header(int columnCount, int date, int amount, int currency, int description, int partner) {}

    /** A valid row. The amount always has two decimals; the currency is upper case. */
    public record Row(int lineNo, LocalDate date, BigDecimal amount, String currency, String description, String partner) {

        /** The normalised content used for duplicate detection (see the spec). */
        public String canonicalKey() {
            return date + "|" + amount.toPlainString() + "|" + currency + "|" + normalize(description) + "|" + normalize(partner);
        }
    }

    public record LineError(int lineNo, RowError code) {}

    /** The outcome of parsing a block of data lines. Blank lines are skipped and not counted. */
    public record ParsedLines(List<Row> rows, List<LineError> errors) {
        public int total() {
            return rows.size() + errors.size();
        }
    }

    public static final int MAX_LINE_LENGTH = 10_000;
    public static final int MAX_DESCRIPTION = 500;
    public static final int MAX_PARTNER = 200;

    private static final List<String> REQUIRED = List.of("datum", "osszeg", "penznem", "leiras", "partner");
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999.99");
    private static final LocalDate MIN_DATE = LocalDate.of(1900, 1, 1);
    private static final LocalDate MAX_DATE = LocalDate.of(2100, 12, 31);
    private static final Pattern DATE_ISO = Pattern.compile("([0-9]{4})-([0-9]{2})-([0-9]{2})");
    private static final Pattern DATE_HU = Pattern.compile("([0-9]{4})\\.([0-9]{2})\\.([0-9]{2})\\.?");
    private static final Pattern AMOUNT = Pattern.compile("[+-]?[0-9]+(?:[.,][0-9]{1,2})?");
    private static final Pattern AMOUNT_SPACES = Pattern.compile("[   ]");
    private static final Pattern CURRENCY = Pattern.compile("[A-Za-z]{3}");
    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{Mn}");
    private static final Set<String> ISO_CURRENCIES = Currency.getAvailableCurrencies().stream()
            .map(Currency::getCurrencyCode)
            .collect(Collectors.toUnmodifiableSet());

    private CsvFormat() {}

    /** Thrown for a quoting error inside a line. */
    static final class MalformedLineException extends Exception {
        MalformedLineException() {
            super(null, null, false, false);
        }
    }

    /** @throws ImportFileException HEADER_INVALID if a required column is missing or a name repeats */
    public static Header parseHeader(String line) {
        List<String> names;
        try {
            names = splitFields(line);
        } catch (MalformedLineException e) {
            throw new ImportFileException(ImportFileException.Code.HEADER_INVALID);
        }
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < names.size(); i++) {
            if (index.putIfAbsent(foldHeaderName(names.get(i)), i) != null) {
                throw new ImportFileException(ImportFileException.Code.HEADER_INVALID);
            }
        }
        if (!index.keySet().containsAll(REQUIRED)) {
            throw new ImportFileException(ImportFileException.Code.HEADER_INVALID);
        }
        return new Header(names.size(), index.get("datum"), index.get("osszeg"), index.get("penznem"),
                index.get("leiras"), index.get("partner"));
    }

    /**
     * Parses consecutive data lines; {@code firstLineNo} is the physical line number of the first
     * one (the header is line 1).
     */
    public static ParsedLines parseLines(Header header, int firstLineNo, List<String> lines) {
        List<Row> rows = new ArrayList<>();
        List<LineError> errors = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (isBlank(line)) {
                continue;
            }
            int lineNo = firstLineNo + i;
            Object result = parseRow(header, lineNo, line);
            if (result instanceof Row row) {
                rows.add(row);
            } else {
                errors.add(new LineError(lineNo, (RowError) result));
            }
        }
        return new ParsedLines(rows, errors);
    }

    /** Returns either a {@link Row} or the first {@link RowError} that applies. */
    static Object parseRow(Header h, int lineNo, String line) {
        if (line.length() > MAX_LINE_LENGTH && line.codePointCount(0, line.length()) > MAX_LINE_LENGTH) {
            return RowError.ROW_MALFORMED;
        }
        List<String> f;
        try {
            f = splitFields(line);
        } catch (MalformedLineException e) {
            return RowError.ROW_MALFORMED;
        }
        if (f.size() != h.columnCount()) {
            return RowError.FIELD_COUNT;
        }
        LocalDate date = parseDate(f.get(h.date()));
        if (date == null) {
            return RowError.DATE_INVALID;
        }
        String amountText = AMOUNT_SPACES.matcher(f.get(h.amount())).replaceAll("");
        if (!AMOUNT.matcher(amountText).matches()) {
            return RowError.AMOUNT_INVALID;
        }
        BigDecimal amount = new BigDecimal(amountText.replace(',', '.')).setScale(2);
        if (amount.signum() == 0 || amount.abs().compareTo(MAX_AMOUNT) > 0) {
            return RowError.AMOUNT_OUT_OF_RANGE;
        }
        String currency = f.get(h.currency());
        if (!CURRENCY.matcher(currency).matches() || !ISO_CURRENCIES.contains(currency.toUpperCase(Locale.ROOT))) {
            return RowError.CURRENCY_INVALID;
        }
        String description = f.get(h.description());
        if (description.isEmpty()) {
            return RowError.DESCRIPTION_MISSING;
        }
        if (codePoints(description) > MAX_DESCRIPTION) {
            return RowError.DESCRIPTION_TOO_LONG;
        }
        String partner = f.get(h.partner());
        if (codePoints(partner) > MAX_PARTNER) {
            return RowError.PARTNER_TOO_LONG;
        }
        return new Row(lineNo, date, amount, currency.toUpperCase(Locale.ROOT), description, partner);
    }

    /** Splits on ';' with RFC 4180-style quoting; every value is trimmed. */
    static List<String> splitFields(String line) throws MalformedLineException {
        List<String> fields = new ArrayList<>();
        int i = 0;
        int n = line.length();
        while (true) {
            int j = i;
            while (j < n && (line.charAt(j) == ' ' || line.charAt(j) == '\t')) {
                j++;
            }
            if (j < n && line.charAt(j) == '"') {
                StringBuilder value = new StringBuilder();
                j++;
                while (true) {
                    if (j >= n) {
                        throw new MalformedLineException(); // unterminated quote
                    }
                    char c = line.charAt(j);
                    if (c == '"') {
                        if (j + 1 < n && line.charAt(j + 1) == '"') {
                            value.append('"');
                            j += 2;
                            continue;
                        }
                        j++;
                        break;
                    }
                    value.append(c);
                    j++;
                }
                while (j < n && (line.charAt(j) == ' ' || line.charAt(j) == '\t')) {
                    j++;
                }
                if (j < n && line.charAt(j) != ';') {
                    throw new MalformedLineException(); // characters after the closing quote
                }
                fields.add(trim(value.toString()));
                if (j >= n) {
                    break;
                }
                i = j + 1;
            } else {
                int k = line.indexOf(';', i);
                if (k < 0) {
                    fields.add(trim(line.substring(i)));
                    break;
                }
                fields.add(trim(line.substring(i, k)));
                i = k + 1;
            }
        }
        return fields;
    }

    static LocalDate parseDate(String text) {
        Matcher m = DATE_ISO.matcher(text);
        if (!m.matches()) {
            m = DATE_HU.matcher(text);
            if (!m.matches()) {
                return null;
            }
        }
        try {
            LocalDate d = LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
            return d.isBefore(MIN_DATE) || d.isAfter(MAX_DATE) ? null : d;
        } catch (DateTimeException e) {
            return null;
        }
    }

    public static boolean isBlank(String line) {
        for (int i = 0; i < line.length(); i++) {
            if (!isWhitespace(line.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** NFC, whitespace runs collapsed to one space, trimmed, lower case. */
    static String normalize(String s) {
        String nfc = Normalizer.normalize(s, Normalizer.Form.NFC);
        return WHITESPACE_RUN.matcher(nfc).replaceAll(" ").strip().toLowerCase(Locale.ROOT);
    }

    static String foldHeaderName(String name) {
        String decomposed = Normalizer.normalize(trim(name).toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return COMBINING_MARKS.matcher(decomposed).replaceAll("");
    }

    private static String trim(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isWhitespace(s.charAt(start))) {
            start++;
        }
        while (end > start && isWhitespace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    private static boolean isWhitespace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    private static int codePoints(String s) {
        return s.codePointCount(0, s.length());
    }
}
