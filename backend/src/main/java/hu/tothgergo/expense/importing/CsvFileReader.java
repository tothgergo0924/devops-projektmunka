package hu.tothgergo.expense.importing;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackInputStream;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Reads an uploaded CSV as a stream: checks the encoding (strict UTF-8, optional BOM) and the
 * header, then hands over the data lines in parts of at most {@code partLines} lines. The whole
 * file is never held in memory.
 */
public final class CsvFileReader {

    /** A block of consecutive data lines; {@code firstLineNo} is the physical line number of the first. */
    public record Part(int partNo, int firstLineNo, List<String> lines) {}

    private CsvFileReader() {}

    /**
     * @return the header line
     * @throws ImportFileException EMPTY_FILE, ENCODING_INVALID or HEADER_INVALID
     */
    public static String read(InputStream in, int partLines, Consumer<Part> sink) {
        try (LineReader lines = new LineReader(utf8Reader(in))) {
            String header = lines.next();
            if (header == null) {
                throw new ImportFileException(ImportFileException.Code.EMPTY_FILE);
            }
            if (CsvFormat.isBlank(header)) {
                for (String line = lines.next(); line != null; line = lines.next()) {
                    if (!CsvFormat.isBlank(line)) {
                        throw new ImportFileException(ImportFileException.Code.HEADER_INVALID);
                    }
                }
                throw new ImportFileException(ImportFileException.Code.EMPTY_FILE);
            }
            CsvFormat.parseHeader(header);

            int partNo = 0;
            int lineNo = 1;
            List<String> buffer = new ArrayList<>(partLines);
            for (String line = lines.next(); line != null; line = lines.next()) {
                lineNo++;
                buffer.add(line);
                if (buffer.size() == partLines) {
                    sink.accept(new Part(partNo++, lineNo - buffer.size() + 1, buffer));
                    buffer = new ArrayList<>(partLines);
                }
            }
            if (!buffer.isEmpty()) {
                sink.accept(new Part(partNo, lineNo - buffer.size() + 1, buffer));
            }
            return header;
        } catch (CharacterCodingException e) {
            throw new ImportFileException(ImportFileException.Code.ENCODING_INVALID);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Reader utf8Reader(InputStream in) throws IOException {
        PushbackInputStream pushback = new PushbackInputStream(in, 3);
        byte[] bom = pushback.readNBytes(3);
        boolean hasBom = bom.length == 3 && (bom[0] & 0xff) == 0xEF && (bom[1] & 0xff) == 0xBB && (bom[2] & 0xff) == 0xBF;
        if (!hasBom) {
            pushback.unread(bom);
        }
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        return new InputStreamReader(pushback, decoder);
    }

    /** Splits on '\n' and drops a trailing '\r' (LF and CRLF files). NUL characters are rejected. */
    static final class LineReader implements AutoCloseable {
        private final Reader reader;
        private final char[] buf = new char[8192];
        private int pos;
        private int len;

        LineReader(Reader reader) {
            this.reader = reader;
        }

        String next() throws IOException {
            StringBuilder line = new StringBuilder();
            while (true) {
                if (pos == len) {
                    len = reader.read(buf);
                    pos = 0;
                    if (len <= 0) {
                        len = 0;
                        return line.isEmpty() ? null : stripCr(line);
                    }
                }
                char c = buf[pos++];
                if (c == '\n') {
                    return stripCr(line);
                }
                if (c == '\0') {
                    throw new CharacterCodingException(); // PostgreSQL text cannot store NUL
                }
                line.append(c);
            }
        }

        private static String stripCr(StringBuilder line) {
            int n = line.length();
            return n > 0 && line.charAt(n - 1) == '\r' ? line.substring(0, n - 1) : line.toString();
        }

        @Override
        public void close() throws IOException {
            reader.close();
        }
    }
}
