package hu.tothgergo.expense.ledger;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CategoryRepository extends JpaRepository<Category, Long> {

    List<Category> findByUserIdOrderByName(long userId);

    Optional<Category> findByIdAndUserId(long id, long userId);

    boolean existsByUserIdAndName(long userId, String name);
}
