package hu.tothgergo.expense.importing;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ImportErrorRepository extends JpaRepository<ImportError, Long> {

    List<ImportError> findByJobIdOrderByLineNo(long jobId);
}
