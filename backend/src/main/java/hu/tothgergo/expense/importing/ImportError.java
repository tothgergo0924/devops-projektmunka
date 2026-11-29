package hu.tothgergo.expense.importing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/** An invalid row of an imported file: its line number and error code. */
@Entity
@Table(name = "import_error", indexes = @Index(name = "import_error_job", columnList = "job_id"))
public class ImportError {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "job_id", nullable = false)
    private long jobId;

    @Column(nullable = false)
    private int lineNo;

    @Column(nullable = false, length = 40)
    private String code;

    protected ImportError() {}

    ImportError(long jobId, int lineNo, String code) {
        this.jobId = jobId;
        this.lineNo = lineNo;
        this.code = code;
    }

    int getLineNo() {
        return lineNo;
    }

    String getCode() {
        return code;
    }
}
