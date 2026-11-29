package hu.tothgergo.expense.importing;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ImportPartRepository extends JpaRepository<ImportPart, Long> {

    Optional<ImportPart> findByJobIdAndPartNo(long jobId, int partNo);

    @Modifying
    @Query("delete from ImportPart p where p.jobId = :jobId")
    int deleteByJob(long jobId);
}
