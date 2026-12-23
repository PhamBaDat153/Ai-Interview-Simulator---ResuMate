package resumate.source.Model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.Length;

import java.time.Instant;

/**
 * Một lần đánh giá CV trong lịch sử của người dùng. Chỉ lưu kết quả, không lưu nội dung CV.
 */
@Entity
@Table(name = "cv_evaluation_records",
        indexes = @Index(name = "idx_cv_evaluation_user_created", columnList = "user_id, created_at"))
@Getter
@Setter
@NoArgsConstructor
public class CvEvaluationRecord {

    @Id
    @Column(length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private UserAccount user;

    // Dòng đầu của mô tả công việc, hoặc tên file.
    @Column(nullable = false)
    private String title;

    // Tên file CV, hoặc ghi chú CV được dán trực tiếp.
    @Column(nullable = false)
    private String detail;

    @Column(nullable = false)
    private Integer score;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    // EvaluationResponse dạng JSON.
    @Column(nullable = false, length = Length.LONG32)
    private String result;
}
