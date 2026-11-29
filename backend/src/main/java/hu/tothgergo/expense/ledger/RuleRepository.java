package hu.tothgergo.expense.ledger;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface RuleRepository extends JpaRepository<CategorizationRule, Long> {

    /** In the order they are applied: lowest priority first, then the oldest. */
    @EntityGraph(attributePaths = "category")
    List<CategorizationRule> findByUserIdOrderByPriorityAscIdAsc(long userId);

    Optional<CategorizationRule> findByIdAndUserId(long id, long userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from CategorizationRule r where r.category.id = :categoryId")
    int deleteByCategory(long categoryId);
}
