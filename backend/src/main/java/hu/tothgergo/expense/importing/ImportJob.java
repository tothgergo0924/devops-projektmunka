package hu.tothgergo.expense.importing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

/**
 * One uploaded file and the progress of its processing. The application instances take jobs
 * from this table (see {@link ImportJobRepository#findClaimable}).
 *
 * <p>{@code @Version} (optimistic locking) guards the take-over: if another instance has taken
 * the job meanwhile, the old owner's next commit fails and its part is rolled back.
 */
@Entity
@Table(name = "import_job", indexes = @Index(name = "import_job_queue", columnList = "status, created_at"))
public class ImportJob {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private long userId;

    @Column(nullable = false)
    private String fileName;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private ImportStatus status;

    @Column(length = 40)
    private String failure;

    @Column(columnDefinition = "text")
    private String header;

    private int partCount;
    private int nextPart;
    private int totalRows;
    private int importedRows;
    private int duplicateRows;
    private int errorRows;
    private int attempts;

    @Column(length = 100)
    private String lockedBy;

    private Instant heartbeatAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    private Instant finishedAt;

    @Version
    private long version;

    protected ImportJob() {}

    static ImportJob uploading(long userId, String fileName) {
        ImportJob job = new ImportJob();
        job.userId = userId;
        job.fileName = fileName;
        job.status = ImportStatus.UPLOADING;
        return job;
    }

    static ImportJob failed(long userId, String fileName, String failure) {
        ImportJob job = uploading(userId, fileName);
        job.status = ImportStatus.FAILED;
        job.failure = failure;
        job.finishedAt = Instant.now();
        return job;
    }

    void queue(String header, int partCount) {
        this.header = header;
        this.partCount = partCount;
        this.status = ImportStatus.QUEUED;
    }

    void claim(String workerId, Instant now) {
        status = ImportStatus.RUNNING;
        lockedBy = workerId;
        heartbeatAt = now;
        attempts++;
    }

    /** True if this worker still owns the job and the given part is the next one. */
    boolean isProcessedBy(String workerId, int partNo) {
        return status == ImportStatus.RUNNING && workerId.equals(lockedBy) && nextPart == partNo;
    }

    void partDone(int total, int imported, int duplicates, int errors, Instant now) {
        nextPart++;
        totalRows += total;
        importedRows += imported;
        duplicateRows += duplicates;
        errorRows += errors;
        heartbeatAt = now;
    }

    void finish(String failure, Instant now) {
        status = failure != null ? ImportStatus.FAILED
                : errorRows > 0 ? ImportStatus.COMPLETED_WITH_ERRORS : ImportStatus.COMPLETED;
        this.failure = failure;
        finishedAt = now;
        lockedBy = null;
    }

    /** Graceful shutdown: back to the queue, another instance continues at once. */
    void release() {
        status = ImportStatus.QUEUED;
        lockedBy = null;
    }

    public Long getId() {
        return id;
    }

    public long getUserId() {
        return userId;
    }

    public String getFileName() {
        return fileName;
    }

    public ImportStatus getStatus() {
        return status;
    }

    public String getFailure() {
        return failure;
    }

    public String getHeader() {
        return header;
    }

    public int getPartCount() {
        return partCount;
    }

    public int getNextPart() {
        return nextPart;
    }

    public int getTotalRows() {
        return totalRows;
    }

    public int getImportedRows() {
        return importedRows;
    }

    public int getDuplicateRows() {
        return duplicateRows;
    }

    public int getErrorRows() {
        return errorRows;
    }

    public int getAttempts() {
        return attempts;
    }

    public String getLockedBy() {
        return lockedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }
}
