package hu.tothgergo.expense;

import static hu.tothgergo.expense.TestApi.intOf;
import static org.assertj.core.api.Assertions.assertThat;

import hu.tothgergo.expense.importing.ImportWorker;
import hu.tothgergo.expense.ledger.BankTransactionRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Recovery path: an instance dies in the middle of an import, another one takes the job over
 * and finishes it. The result must be the same as without the interruption: no duplicated and
 * no missing rows.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "expense.import.worker-enabled=false", "expense.import.part-lines=100"})
class ImportResumeTest {

    private static final String FILE = "04-teljes-ev-2025.csv"; // 2414 rows = 25 parts of 100 lines

    @Value("${local.server.port}")
    int port;

    @Autowired
    ImportWorker worker;

    @Autowired
    BankTransactionRepository transactions;

    @Autowired
    TransactionTemplate tx;

    @PersistenceContext
    EntityManager entityManager;

    @Test
    void anInterruptedImportIsTakenOverAndFinishedWithoutDuplicates() {
        TestApi api = TestApi.newUser(port);
        Object jobId = api.upload(FILE, Samples.bytes(FILE)).json().get("id");

        // Instance A processes 7 parts and then "dies": the job stays RUNNING with A's lock.
        assertThat(worker.processNextJob("instance-A", 7)).isTrue();
        Map<String, Object> job = api.get("/api/imports/" + jobId).json();
        assertThat(job.get("status")).isEqualTo("RUNNING");
        assertThat(intOf(job, "nextPart")).isEqualTo(7);

        // While A's heartbeat is fresh, no other instance may take the job.
        assertThat(worker.processNextJob("instance-B", Integer.MAX_VALUE)).isFalse();

        // A's heartbeat goes stale (simulated instead of waiting a minute); B takes over and finishes.
        tx.executeWithoutResult(status -> entityManager
                .createQuery("update ImportJob j set j.heartbeatAt = :past where j.id = :id")
                .setParameter("past", Instant.now().minus(2, ChronoUnit.MINUTES))
                .setParameter("id", ((Number) jobId).longValue())
                .executeUpdate());
        assertThat(worker.processNextJob("instance-B", Integer.MAX_VALUE)).isTrue();

        job = api.get("/api/imports/" + jobId).json();
        Map<String, Object> expected = Samples.files().get(FILE);
        assertThat(job.get("status")).isEqualTo(expected.get("status"));
        assertThat(intOf(job, "totalRows")).isEqualTo(intOf(expected, "total_rows"));
        assertThat(intOf(job, "importedRows")).isEqualTo(intOf(expected, "imported"));
        assertThat(intOf(job, "duplicateRows")).isZero();
        assertThat(intOf(job, "attempts")).isEqualTo(2);

        long stored = transactions.countByJobId(((Number) jobId).longValue());
        assertThat(stored).isEqualTo(intOf(expected, "imported"));
    }
}
