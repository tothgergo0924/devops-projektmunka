package hu.tothgergo.expense.importing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * How many valid rows with the same content (key hash) a job has seen so far: the "occurrence
 * index" of the duplicate detection. It is stored in the database together with each part, so a
 * job taken over by another instance continues with the right numbers. Deleted when the job finishes.
 */
@Entity
@Table(name = "import_key_count", uniqueConstraints = @UniqueConstraint(columnNames = {"job_id", "key_hash"}))
public class ImportKeyCount {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "import_key_count_seq")
    @SequenceGenerator(name = "import_key_count_seq", sequenceName = "import_key_count_seq", allocationSize = 500)
    private Long id;

    @Column(name = "job_id", nullable = false)
    private long jobId;

    @Column(name = "key_hash", nullable = false, length = 64)
    private String keyHash;

    @Column(nullable = false)
    private int seen;

    protected ImportKeyCount() {}

    ImportKeyCount(long jobId, String keyHash) {
        this.jobId = jobId;
        this.keyHash = keyHash;
    }

    String getKeyHash() {
        return keyHash;
    }

    int getSeen() {
        return seen;
    }

    void add(int count) {
        seen += count;
    }
}
