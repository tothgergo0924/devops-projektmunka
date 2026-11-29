package hu.tothgergo.expense;

/** 404. Also used when the resource exists but belongs to another user. */
public class NotFoundException extends RuntimeException {
    public NotFoundException(String what) {
        super(what + " not found");
    }
}
