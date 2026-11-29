package hu.tothgergo.expense.importing;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ImportKeyCountRepository extends JpaRepository<ImportKeyCount, Long> {

    List<ImportKeyCount> findByJobIdAndKeyHashIn(long jobId, Collection<String> keyHashes);

    @Modifying
    @Query("delete from ImportKeyCount k where k.jobId = :jobId")
    int deleteByJob(long jobId);
}
