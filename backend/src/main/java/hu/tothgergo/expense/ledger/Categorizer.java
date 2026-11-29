package hu.tothgergo.expense.ledger;

import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Locale;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies the user's rules: a transaction gets the category of the first rule (lowest priority,
 * then oldest) whose keyword appears in its description or partner, case-insensitively.
 * Manually set categories are never changed.
 */
@Service
public class Categorizer {

    /** The rules of one user, loaded once and applied to many transactions. */
    public record Rules(List<Rule> rules) {
        Long categoryIdFor(String description, String partner) {
            String d = description.toLowerCase(Locale.ROOT);
            String p = partner.toLowerCase(Locale.ROOT);
            for (Rule rule : rules) {
                if (d.contains(rule.keyword()) || p.contains(rule.keyword())) {
                    return rule.categoryId();
                }
            }
            return null;
        }
    }

    record Rule(String keyword, long categoryId) {}

    private static final int PAGE = 1000;

    private final RuleRepository rules;
    private final CategoryRepository categories;
    private final BankTransactionRepository transactions;
    private final EntityManager entityManager;

    Categorizer(RuleRepository rules, CategoryRepository categories, BankTransactionRepository transactions, EntityManager entityManager) {
        this.rules = rules;
        this.categories = categories;
        this.transactions = transactions;
        this.entityManager = entityManager;
    }

    public Rules rulesOf(long userId) {
        return new Rules(rules.findByUserIdOrderByPriorityAscIdAsc(userId).stream()
                .map(r -> new Rule(r.getKeyword().toLowerCase(Locale.ROOT), r.getCategory().getId()))
                .toList());
    }

    /** Must run inside a transaction (the import worker's part transaction or a request). */
    public void apply(BankTransaction transaction, Rules rules) {
        Long categoryId = rules.categoryIdFor(transaction.getDescription(), transaction.getPartner());
        transaction.setRuleCategory(categoryId == null ? null : categories.getReferenceById(categoryId));
    }

    /** After a rule or category change: re-applies the rules to all of the user's transactions. */
    @Transactional
    public void categorizeAll(long userId) {
        Rules current = rulesOf(userId);
        int page = 0;
        Slice<BankTransaction> slice;
        do {
            slice = transactions.findByUserIdAndCategoryManualFalse(userId, PageRequest.of(page++, PAGE, Sort.by("id")));
            slice.forEach(t -> apply(t, current));
            entityManager.flush();
            entityManager.clear(); // keep memory flat for large accounts
        } while (slice.hasNext());
    }
}
