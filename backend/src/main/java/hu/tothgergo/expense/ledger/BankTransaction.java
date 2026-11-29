package hu.tothgergo.expense.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One imported bank transaction. The unique (user_id, fingerprint) key is what makes a
 * re-uploaded or overlapping file produce no duplicates.
 */
@Entity
@Table(name = "bank_transaction",
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "fingerprint"}),
        indexes = {
            @Index(name = "bank_transaction_user_date", columnList = "user_id, booking_date"),
            @Index(name = "bank_transaction_job", columnList = "job_id")
        })
public class BankTransaction {

    // A sequence (not IDENTITY) lets Hibernate insert the rows of a part in JDBC batches.
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "bank_transaction_seq")
    @SequenceGenerator(name = "bank_transaction_seq", sequenceName = "bank_transaction_seq", allocationSize = 500)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private long userId;

    @Column(name = "job_id")
    private Long jobId;

    @Column(name = "booking_date", nullable = false)
    private LocalDate bookingDate;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(nullable = false, length = 500)
    private String description;

    @Column(nullable = false, length = 200)
    private String partner;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private Category category;

    @Column(nullable = false)
    private boolean categoryManual;

    @Column(name = "fingerprint", nullable = false, length = 64)
    private String fingerprint;

    protected BankTransaction() {}

    public BankTransaction(long userId, long jobId, LocalDate bookingDate, BigDecimal amount, String currency,
                           String description, String partner, String fingerprint) {
        this.userId = userId;
        this.jobId = jobId;
        this.bookingDate = bookingDate;
        this.amount = amount;
        this.currency = currency;
        this.description = description;
        this.partner = partner;
        this.fingerprint = fingerprint;
    }

    /** Set by the rules; never overrides a manual choice. */
    void setRuleCategory(Category category) {
        if (!categoryManual) {
            this.category = category;
        }
    }

    void setManualCategory(Category category) {
        this.category = category;
        this.categoryManual = true;
    }

    void clearManualCategory() {
        this.category = null;
        this.categoryManual = false;
    }

    public Long getId() {
        return id;
    }

    public LocalDate getBookingDate() {
        return bookingDate;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public String getDescription() {
        return description;
    }

    public String getPartner() {
        return partner;
    }

    public Category getCategory() {
        return category;
    }

    public boolean isCategoryManual() {
        return categoryManual;
    }
}
