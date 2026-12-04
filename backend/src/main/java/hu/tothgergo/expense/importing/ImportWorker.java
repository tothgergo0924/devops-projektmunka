package hu.tothgergo.expense.importing;

import hu.tothgergo.expense.ledger.BankTransaction;
import hu.tothgergo.expense.ledger.BankTransactionRepository;
import hu.tothgergo.expense.ledger.Categorizer;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Processes queued import jobs, one stored part per transaction.
 *
 * <ul>
 *   <li>Every application instance runs a worker. A job is taken with {@code SELECT ... FOR
 *       UPDATE SKIP LOCKED}, so two instances never take the same job.
 *   <li>Each part is one transaction: its rows, its errors and the job's progress are committed
 *       together. If the instance dies, the part is rolled back and nothing is half-written.
 *   <li>The worker refreshes the job's heartbeat after every part. A RUNNING job whose heartbeat
 *       is older than {@code staleAfter} is taken over by another instance, which continues
 *       from {@code nextPart}. The old owner's next commit then fails ({@code @Version}).
 *   <li>Rows whose fingerprint the user already has are counted as duplicates and not stored.
 *   <li>Every finished import is measured ({@code expense.import.duration}): this is the import SLI.
 * </ul>
 */
@Service
public class ImportWorker {

    private static final Logger log = LoggerFactory.getLogger(ImportWorker.class);

    /** Imports of at most this many rows are "small": the import SLO is about them (docs/terv.md). */
    static final int SMALL_IMPORT_ROWS = 10_000;

    private final ImportJobRepository jobs;
    private final ImportPartRepository parts;
    private final ImportErrorRepository errors;
    private final ImportKeyCountRepository keyCounts;
    private final BankTransactionRepository transactions;
    private final Categorizer categorizer;
    private final TransactionTemplate tx;
    private final ImportProperties props;
    private final MeterRegistry metrics;
    private final AtomicBoolean stopping = new AtomicBoolean(false);

    ImportWorker(ImportJobRepository jobs, ImportPartRepository parts, ImportErrorRepository errors,
                 ImportKeyCountRepository keyCounts, BankTransactionRepository transactions, Categorizer categorizer,
                 TransactionTemplate tx, ImportProperties props, MeterRegistry metrics) {
        this.jobs = jobs;
        this.parts = parts;
        this.errors = errors;
        this.keyCounts = keyCounts;
        this.transactions = transactions;
        this.categorizer = categorizer;
        this.tx = tx;
        this.props = props;
        this.metrics = metrics;
        // Registered up front, so Prometheus sees every series from zero (not only from the first import).
        for (String size : List.of("small", "large")) {
            for (ImportStatus status : List.of(ImportStatus.COMPLETED, ImportStatus.COMPLETED_WITH_ERRORS, ImportStatus.FAILED)) {
                durationTimer(size, status);
            }
        }
    }

    /** What the worker needs to know about the job it has taken. */
    private record Claim(long id, long userId, String header, int partCount, int nextPart, int attempts) {}

    private static final class LostJobException extends RuntimeException {}

    /** Processes jobs until the queue is empty or the application is shutting down. */
    public void processAvailableJobs(String workerId) {
        while (!stopping.get() && processNextJob(workerId, Integer.MAX_VALUE)) {
            // keep going
        }
    }

    /**
     * Takes one job and processes at most {@code maxParts} of its parts. Stopping early leaves
     * the job RUNNING, exactly as a crashed instance would (used by the recovery test).
     *
     * @return false if there was no job to take
     */
    public boolean processNextJob(String workerId, int maxParts) {
        Claim job = tx.execute(status -> claim(workerId));
        if (job == null) {
            return false;
        }
        if (job.attempts() > props.maxAttempts()) {
            log.warn("Import job {} failed {} times, giving up", job.id(), job.attempts() - 1);
            finish(job, workerId, "PROCESSING_ERROR");
            return true;
        }
        if (job.attempts() > 1) {
            log.info("Import job {} taken over by {} at part {}/{}", job.id(), workerId, job.nextPart(), job.partCount());
        }

        CsvFormat.Header header = CsvFormat.parseHeader(job.header());
        Categorizer.Rules rules = categorizer.rulesOf(job.userId());
        int processed = 0;
        for (int part = job.nextPart(); part < job.partCount(); part++) {
            if (processed == maxParts) {
                return true;
            }
            if (stopping.get()) {
                release(job, workerId);
                return true;
            }
            try {
                processPart(job, workerId, header, rules, part);
            } catch (LostJobException e) {
                log.warn("Import job {} was taken over by another instance; {} stops", job.id(), workerId);
                return true;
            }
            processed++;
            pause();
        }
        finish(job, workerId, null);
        return true;
    }

    private Claim claim(String workerId) {
        Instant now = Instant.now();
        List<ImportJob> found = jobs.findClaimable(ImportStatus.QUEUED, ImportStatus.RUNNING,
                now.minus(props.staleAfter()), Limit.of(1));
        if (found.isEmpty()) {
            return null;
        }
        ImportJob job = found.get(0);
        job.claim(workerId, now);
        return new Claim(job.getId(), job.getUserId(), job.getHeader(), job.getPartCount(), job.getNextPart(), job.getAttempts());
    }

    /** One part in one transaction; retried if a parallel import of the same user inserted the same row. */
    private void processPart(Claim claim, String workerId, CsvFormat.Header header, Categorizer.Rules rules, int partNo) {
        for (int attempt = 1; ; attempt++) {
            try {
                tx.executeWithoutResult(status -> storePart(claim, workerId, header, rules, partNo));
                return;
            } catch (OptimisticLockingFailureException e) {
                throw new LostJobException(); // someone else took the job between our read and commit
            } catch (DataIntegrityViolationException e) {
                if (attempt == 3) {
                    throw e;
                }
            }
        }
    }

    private void storePart(Claim claim, String workerId, CsvFormat.Header header, Categorizer.Rules rules, int partNo) {
        ImportJob job = jobs.findById(claim.id()).orElseThrow();
        if (!job.isProcessedBy(workerId, partNo)) {
            throw new LostJobException();
        }
        ImportPart part = parts.findByJobIdAndPartNo(claim.id(), partNo).orElseThrow();
        List<String> lines = Arrays.asList(part.getContent().split("\n", -1));
        CsvFormat.ParsedLines parsed = CsvFormat.parseLines(header, part.getFirstLineNo(), lines);

        int imported = storeRows(claim, parsed.rows(), rules);
        errors.saveAll(parsed.errors().stream()
                .map(e -> new ImportError(claim.id(), e.lineNo(), e.code().name()))
                .toList());
        job.partDone(parsed.total(), imported, parsed.rows().size() - imported, parsed.errors().size(), Instant.now());
    }

    /** Stores the new rows of a part; returns how many were new (the rest are duplicates). */
    private int storeRows(Claim claim, List<CsvFormat.Row> rows, Categorizer.Rules rules) {
        if (rows.isEmpty()) {
            return 0;
        }
        // Occurrence index: the n-th row with the same content in this file gets index n, so two
        // identical purchases on the same day stay two transactions. The counters are stored.
        List<String> keyHashes = new ArrayList<>(rows.size());
        Map<String, Integer> countInPart = new LinkedHashMap<>();
        for (CsvFormat.Row row : rows) {
            String keyHash = sha256(row.canonicalKey());
            keyHashes.add(keyHash);
            countInPart.merge(keyHash, 1, Integer::sum);
        }
        Map<String, ImportKeyCount> counters = new HashMap<>();
        keyCounts.findByJobIdAndKeyHashIn(claim.id(), countInPart.keySet()).forEach(c -> counters.put(c.getKeyHash(), c));
        Map<String, Integer> seen = new HashMap<>();
        countInPart.forEach((keyHash, count) -> {
            ImportKeyCount counter = counters.computeIfAbsent(keyHash, k -> new ImportKeyCount(claim.id(), k));
            seen.put(keyHash, counter.getSeen());
            counter.add(count);
        });
        keyCounts.saveAll(counters.values());

        List<String> fingerprints = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            int occurrence = seen.merge(keyHashes.get(i), 1, Integer::sum) - 1;
            fingerprints.add(sha256(claim.userId() + "|" + rows.get(i).canonicalKey() + "#" + occurrence));
        }
        Set<String> existing = new HashSet<>(transactions.findExistingFingerprints(claim.userId(), fingerprints));

        List<BankTransaction> fresh = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            if (existing.contains(fingerprints.get(i))) {
                continue;
            }
            CsvFormat.Row row = rows.get(i);
            BankTransaction transaction = new BankTransaction(claim.userId(), claim.id(), row.date(), row.amount(),
                    row.currency(), row.description(), row.partner(), fingerprints.get(i));
            categorizer.apply(transaction, rules);
            fresh.add(transaction);
        }
        transactions.saveAll(fresh);
        return fresh.size();
    }

    private void finish(Claim claim, String workerId, String failure) {
        ImportJob finished = tx.execute(status -> {
            ImportJob job = jobs.findById(claim.id()).orElseThrow();
            if (!workerId.equals(job.getLockedBy())) {
                return null;
            }
            job.finish(failure, Instant.now());
            keyCounts.deleteByJob(claim.id());
            parts.deleteByJob(claim.id());
            log.info("Import job {} finished: {}", claim.id(), job.getStatus());
            return job;
        });
        if (finished != null) {
            String size = finished.getTotalRows() <= SMALL_IMPORT_ROWS ? "small" : "large";
            durationTimer(size, finished.getStatus())
                    .record(Duration.between(finished.getCreatedAt(), finished.getFinishedAt()));
        }
    }

    /** Time from the upload to the end of processing. The 60 s bucket is the threshold of the SLO. */
    private Timer durationTimer(String size, ImportStatus status) {
        return Timer.builder("expense.import.duration")
                .description("Time from the upload to the end of processing")
                .tag("size", size)
                .tag("status", status.name())
                .serviceLevelObjectives(Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ofSeconds(60),
                        Duration.ofMinutes(2), Duration.ofMinutes(5))
                .register(metrics);
    }

    private void release(Claim claim, String workerId) {
        tx.executeWithoutResult(status -> {
            ImportJob job = jobs.findById(claim.id()).orElseThrow();
            if (workerId.equals(job.getLockedBy())) {
                job.release();
                log.info("Import job {} released by {} (shutting down)", claim.id(), workerId);
            }
        });
    }

    private void pause() {
        if (!props.partDelay().isZero()) {
            try {
                Thread.sleep(props.partDelay());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Kubernetes sends SIGTERM: finish the current part, then hand the job back (see {@link #release}). */
    @EventListener(ContextClosedEvent.class)
    void onShutdown() {
        stopping.set(true);
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
