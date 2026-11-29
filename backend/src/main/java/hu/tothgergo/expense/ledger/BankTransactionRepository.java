package hu.tothgergo.expense.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface BankTransactionRepository extends JpaRepository<BankTransaction, Long> {

    /** Which of these fingerprints the user already has (duplicate detection, one query per part). */
    @Query("select t.fingerprint from BankTransaction t where t.userId = :userId and t.fingerprint in :fingerprints")
    List<String> findExistingFingerprints(long userId, Collection<String> fingerprints);

    long countByJobId(long jobId);

    Optional<BankTransaction> findByIdAndUserId(long id, long userId);

    @Query("""
            select t from BankTransaction t left join fetch t.category
             where t.userId = :userId and t.bookingDate >= :from and t.bookingDate < :to
             order by t.bookingDate, t.id""")
    List<BankTransaction> findMonth(long userId, LocalDate from, LocalDate to, Limit limit);

    /** For re-applying the rules, page by page. */
    Slice<BankTransaction> findByUserIdAndCategoryManualFalse(long userId, Pageable pageable);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update BankTransaction t set t.category = null, t.categoryManual = false where t.category.id = :categoryId")
    int clearCategory(long categoryId);

    @Query("select distinct year(t.bookingDate), month(t.bookingDate) from BankTransaction t where t.userId = :userId")
    List<Object[]> findMonths(long userId);

    interface CurrencyTotal {
        String getCurrency();

        long getTxCount();

        BigDecimal getIncome();

        BigDecimal getExpense();

        BigDecimal getNet();
    }

    @Query("""
            select t.currency as currency, count(t) as txCount,
                   sum(case when t.amount > 0 then t.amount else 0 end) as income,
                   sum(case when t.amount < 0 then t.amount else 0 end) as expense,
                   sum(t.amount) as net
              from BankTransaction t
             where t.userId = :userId and t.bookingDate >= :from and t.bookingDate < :to
             group by t.currency
             order by t.currency""")
    List<CurrencyTotal> totalsByCurrency(long userId, LocalDate from, LocalDate to);

    interface CategoryTotal {
        String getCategory();

        String getCurrency();

        long getTxCount();

        BigDecimal getTotal();
    }

    @Query("""
            select c.name as category, t.currency as currency, count(t) as txCount, sum(t.amount) as total
              from BankTransaction t left join t.category c
             where t.userId = :userId and t.bookingDate >= :from and t.bookingDate < :to
             group by c.name, t.currency
             order by c.name nulls last, t.currency""")
    List<CategoryTotal> totalsByCategory(long userId, LocalDate from, LocalDate to);
}
