package hu.tothgergo.expense.importing;

/** A file-level problem: nothing from the file is imported. */
public class ImportFileException extends RuntimeException {

    public enum Code { EMPTY_FILE, ENCODING_INVALID, HEADER_INVALID }

    private final Code code;

    public ImportFileException(Code code) {
        super(code.name());
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
