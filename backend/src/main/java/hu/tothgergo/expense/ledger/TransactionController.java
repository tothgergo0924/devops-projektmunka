package hu.tothgergo.expense.ledger;

import hu.tothgergo.expense.NotFoundException;
import hu.tothgergo.expense.user.Users;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.Principal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Transactions and the monthly summary. Amounts are returned as strings ("-12345.00") to stay exact. */
@RestController
@RequestMapping("/api")
class TransactionController {

    record TransactionView(long id, LocalDate date, String amount, String currency, String description, String partner,
                           Long categoryId, String categoryName, boolean categoryManual) {}

    /** {@code categoryId = null} clears a manual category; the rules apply again. */
    record CategoryChange(Long categoryId) {}

    record CurrencyTotalView(String currency, long count, String income, String expense, String net) {}

    record CategoryTotalView(String category, String currency, long count, String total) {}

    record Summary(String month, List<CurrencyTotalView> totals, List<CategoryTotalView> categories) {}

    private final BankTransactionRepository transactions;
    private final CategoryRepository categories;
    private final Users users;
    private final Categorizer categorizer;

    TransactionController(BankTransactionRepository transactions, CategoryRepository categories, Users users, Categorizer categorizer) {
        this.transactions = transactions;
        this.categories = categories;
        this.users = users;
        this.categorizer = categorizer;
    }

    /** The months that have transactions, newest first ("2026-08"). */
    @GetMapping("/months")
    List<String> months(Principal principal) {
        return transactions.findMonths(users.idOf(principal)).stream()
                .map(ym -> YearMonth.of(((Number) ym[0]).intValue(), ((Number) ym[1]).intValue()))
                .sorted(Comparator.reverseOrder())
                .map(YearMonth::toString)
                .toList();
    }

    @GetMapping("/transactions")
    @Transactional(readOnly = true)
    List<TransactionView> transactions(@RequestParam String month, Principal principal) {
        YearMonth ym = YearMonth.parse(month);
        return transactions.findMonth(users.idOf(principal), ym.atDay(1), ym.plusMonths(1).atDay(1), Limit.of(2000)).stream()
                .map(t -> new TransactionView(t.getId(), t.getBookingDate(), money(t.getAmount()), t.getCurrency(),
                        t.getDescription(), t.getPartner(),
                        t.getCategory() == null ? null : t.getCategory().getId(),
                        t.getCategory() == null ? null : t.getCategory().getName(),
                        t.isCategoryManual()))
                .toList();
    }

    @PatchMapping("/transactions/{id}")
    @Transactional
    void changeCategory(@PathVariable long id, @RequestBody CategoryChange body, Principal principal) {
        long userId = users.idOf(principal);
        BankTransaction transaction = transactions.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new NotFoundException("transaction " + id));
        if (body.categoryId() == null) {
            transaction.clearManualCategory();
            categorizer.apply(transaction, categorizer.rulesOf(userId));
        } else {
            Category category = categories.findByIdAndUserId(body.categoryId(), userId)
                    .orElseThrow(() -> new NotFoundException("category " + body.categoryId()));
            transaction.setManualCategory(category);
        }
    }

    @GetMapping("/summary")
    Summary summary(@RequestParam String month, Principal principal) {
        YearMonth ym = YearMonth.parse(month);
        long userId = users.idOf(principal);
        LocalDate from = ym.atDay(1);
        LocalDate to = ym.plusMonths(1).atDay(1);
        List<CurrencyTotalView> totals = transactions.totalsByCurrency(userId, from, to).stream()
                .map(t -> new CurrencyTotalView(t.getCurrency(), t.getTxCount(), money(t.getIncome()), money(t.getExpense()), money(t.getNet())))
                .toList();
        List<CategoryTotalView> byCategory = transactions.totalsByCategory(userId, from, to).stream()
                .map(t -> new CategoryTotalView(t.getCategory(), t.getCurrency(), t.getTxCount(), money(t.getTotal())))
                .toList();
        return new Summary(ym.toString(), totals, byCategory);
    }

    private static String money(BigDecimal value) {
        return value.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }
}
