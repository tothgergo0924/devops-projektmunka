package hu.tothgergo.expense.importing;

public enum ImportStatus {
    /** The file is being stored (not yet visible to the workers). */
    UPLOADING,
    QUEUED,
    RUNNING,
    COMPLETED,
    COMPLETED_WITH_ERRORS,
    FAILED
}
