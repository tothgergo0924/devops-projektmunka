package hu.tothgergo.expense.importing;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every instance polls the job table once a second. */
@Component
class ImportScheduler {

    private static final Logger log = LoggerFactory.getLogger(ImportScheduler.class);

    private final ImportWorker worker;
    private final ImportProperties props;
    // In Kubernetes HOSTNAME is the pod name, which makes the logs easy to follow.
    private final String workerId = System.getenv().getOrDefault("HOSTNAME", "local") + "-"
            + UUID.randomUUID().toString().substring(0, 8);

    ImportScheduler(ImportWorker worker, ImportProperties props) {
        this.worker = worker;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${expense.import.poll-interval-ms:1000}")
    void poll() {
        if (!props.workerEnabled()) {
            return;
        }
        try {
            worker.processAvailableJobs(workerId);
        } catch (RuntimeException e) {
            // The job stays RUNNING; after `staleAfter` any instance takes it over and retries.
            log.error("Import processing failed, the job will be retried", e);
        }
    }
}
