package hu.tothgergo.expense.importing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** At most {@code partLines} consecutive lines of an uploaded file. Deleted when the job finishes. */
@Entity
@Table(name = "import_part", uniqueConstraints = @UniqueConstraint(columnNames = {"job_id", "part_no"}))
public class ImportPart {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "job_id", nullable = false)
    private long jobId;

    @Column(name = "part_no", nullable = false)
    private int partNo;

    @Column(nullable = false)
    private int firstLineNo;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    protected ImportPart() {}

    ImportPart(long jobId, int partNo, int firstLineNo, String content) {
        this.jobId = jobId;
        this.partNo = partNo;
        this.firstLineNo = firstLineNo;
        this.content = content;
    }

    int getFirstLineNo() {
        return firstLineNo;
    }

    String getContent() {
        return content;
    }
}
