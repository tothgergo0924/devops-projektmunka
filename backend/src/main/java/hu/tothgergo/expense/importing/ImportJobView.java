package hu.tothgergo.expense.importing;

import java.time.Instant;

/** An import job as the API returns it. */
public record ImportJobView(
        long id,
        String fileName,
        ImportStatus status,
        String failure,
        int partCount,
        int nextPart,
        int totalRows,
        int importedRows,
        int duplicateRows,
        int errorRows,
        int attempts,
        Instant createdAt,
        Instant finishedAt) {

    static ImportJobView of(ImportJob job) {
        return new ImportJobView(job.getId(), job.getFileName(), job.getStatus(), job.getFailure(), job.getPartCount(),
                job.getNextPart(), job.getTotalRows(), job.getImportedRows(), job.getDuplicateRows(), job.getErrorRows(),
                job.getAttempts(), job.getCreatedAt(), job.getFinishedAt());
    }
}
