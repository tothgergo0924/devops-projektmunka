package hu.tothgergo.expense.ledger;

import hu.tothgergo.expense.NotFoundException;
import hu.tothgergo.expense.user.Users;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Categories and categorization rules. Every change re-applies the rules (see {@link Categorizer}). */
@RestController
@RequestMapping("/api")
class CategoryController {

    record CategoryView(long id, String name) {}

    record NewCategory(@NotBlank @Size(max = 100) String name) {}

    record RuleView(long id, String keyword, long categoryId, String categoryName, int priority) {}

    record NewRule(@NotBlank @Size(max = 100) String keyword, @NotNull Long categoryId, @Min(0) @Max(10_000) Integer priority) {}

    private final CategoryRepository categories;
    private final RuleRepository rules;
    private final BankTransactionRepository transactions;
    private final Users users;
    private final Categorizer categorizer;

    CategoryController(CategoryRepository categories, RuleRepository rules, BankTransactionRepository transactions,
                       Users users, Categorizer categorizer) {
        this.categories = categories;
        this.rules = rules;
        this.transactions = transactions;
        this.users = users;
        this.categorizer = categorizer;
    }

    @GetMapping("/categories")
    List<CategoryView> categories(Principal principal) {
        return categories.findByUserIdOrderByName(users.idOf(principal)).stream()
                .map(c -> new CategoryView(c.getId(), c.getName()))
                .toList();
    }

    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    CategoryView createCategory(@Valid @RequestBody NewCategory body, Principal principal) {
        long userId = users.idOf(principal);
        String name = body.name().strip();
        if (categories.existsByUserIdAndName(userId, name)) {
            throw new DuplicateKeyException("category exists");
        }
        Category category = categories.save(new Category(userId, name));
        return new CategoryView(category.getId(), category.getName());
    }

    @DeleteMapping("/categories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteCategory(@PathVariable long id, Principal principal) {
        long userId = users.idOf(principal);
        Category category = categories.findByIdAndUserId(id, userId).orElseThrow(() -> new NotFoundException("category " + id));
        transactions.clearCategory(category.getId());
        rules.deleteByCategory(category.getId());
        categories.deleteById(category.getId());
        categorizer.categorizeAll(userId);
    }

    @GetMapping("/rules")
    List<RuleView> rules(Principal principal) {
        return rules.findByUserIdOrderByPriorityAscIdAsc(users.idOf(principal)).stream()
                .map(r -> new RuleView(r.getId(), r.getKeyword(), r.getCategory().getId(), r.getCategory().getName(), r.getPriority()))
                .toList();
    }

    @PostMapping("/rules")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    RuleView createRule(@Valid @RequestBody NewRule body, Principal principal) {
        long userId = users.idOf(principal);
        Category category = categories.findByIdAndUserId(body.categoryId(), userId)
                .orElseThrow(() -> new NotFoundException("category " + body.categoryId()));
        int priority = body.priority() == null ? 100 : body.priority();
        CategorizationRule rule = rules.save(new CategorizationRule(userId, body.keyword().strip(), category, priority));
        categorizer.categorizeAll(userId);
        return new RuleView(rule.getId(), rule.getKeyword(), category.getId(), category.getName(), priority);
    }

    @DeleteMapping("/rules/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteRule(@PathVariable long id, Principal principal) {
        long userId = users.idOf(principal);
        CategorizationRule rule = rules.findByIdAndUserId(id, userId).orElseThrow(() -> new NotFoundException("rule " + id));
        rules.delete(rule);
        categorizer.categorizeAll(userId);
    }
}
