package hu.tothgergo.expense.importing;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;

public interface ImportJobRepository extends JpaRepository<ImportJob, Long> {

    /**
     * The next job to process: a queued one, or a running one whose instance stopped sending
     * heartbeats. {@code PESSIMISTIC_WRITE} with lock timeout -2 becomes {@code SELECT ... FOR
     * UPDATE SKIP LOCKED} on PostgreSQL, so two instances never get the same job.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("""
            select j from ImportJob j
             where j.status = :queued or (j.status = :running and j.heartbeatAt < :staleBefore)
             order by j.createdAt""")
    List<ImportJob> findClaimable(ImportStatus queued, ImportStatus running, Instant staleBefore, Limit limit);

    Optional<ImportJob> findByIdAndUserId(long id, long userId);

    List<ImportJob> findTop50ByUserIdOrderByIdDesc(long userId);
}
