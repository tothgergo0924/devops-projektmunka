package hu.tothgergo.expense.importing;

import jakarta.persistence.EntityManager;
import java.io.InputStream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Stores an uploaded file in parts and queues it for the workers. File-level problems (empty
 * file, not UTF-8, bad header) are detected here: then nothing is stored except a FAILED job,
 * so the user can see what happened.
 */
@Service
public class ImportUploader {

    private final ImportJobRepository jobs;
    private final ImportPartRepository parts;
    private final EntityManager entityManager;
    private final TransactionTemplate tx;
    private final ImportProperties props;

    ImportUploader(ImportJobRepository jobs, ImportPartRepository parts, EntityManager entityManager,
                   TransactionTemplate tx, ImportProperties props) {
        this.jobs = jobs;
        this.parts = parts;
        this.entityManager = entityManager;
        this.tx = tx;
        this.props = props;
    }

    /** Thrown when the file was rejected; the FAILED job has been recorded. */
    public static class RejectedException extends RuntimeException {
        private final long jobId;
        private final ImportFileException.Code code;

        RejectedException(long jobId, ImportFileException.Code code) {
            super(code.name());
            this.jobId = jobId;
            this.code = code;
        }

        public long jobId() {
            return jobId;
        }

        public ImportFileException.Code code() {
            return code;
        }
    }

    /** @return the id of the new QUEUED job */
    public long upload(long userId, String fileName, InputStream content) {
        try {
            return tx.execute(status -> store(userId, fileName, content));
        } catch (ImportFileException e) {
            // Everything stored so far was rolled back; record the failure in a new transaction.
            ImportJob failed = jobs.save(ImportJob.failed(userId, fileName, e.code().name()));
            throw new RejectedException(failed.getId(), e.code());
        }
    }

    private long store(long userId, String fileName, InputStream content) {
        long jobId = jobs.save(ImportJob.uploading(userId, fileName)).getId();
        int[] partCount = {0};
        String header = CsvFileReader.read(content, props.partLines(), part -> {
            parts.save(new ImportPart(jobId, part.partNo(), part.firstLineNo(), String.join("\n", part.lines())));
            if (++partCount[0] % 20 == 0) {
                // The parts are already inserted; drop them from memory (large files).
                entityManager.flush();
                entityManager.clear();
            }
        });
        jobs.findById(jobId).orElseThrow().queue(header, partCount[0]);
        return jobId;
    }
}
