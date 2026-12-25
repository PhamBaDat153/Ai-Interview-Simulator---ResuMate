package resumate.source.Model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * Số liệu của một buổi phỏng vấn hoặc luyện tập, tính cả khách. Không chứa mã tài khoản, mã buổi hay nội dung,
 * nên không biết được buổi này của ai.
 */
@Entity
@Table(name = "interview_stats", indexes = @Index(name = "idx_interview_stat_created", columnList = "created_at"))
@Getter
@Setter
@NoArgsConstructor
public class InterviewStat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private InterviewStyle style;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private InterviewMode mode;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "candidate_level", nullable = false, length = 20)
    private InterviewLevel level;

    @Column(name = "question_count", nullable = false)
    private int questionCount;

    // Câu xa nhất đã tới (tính từ 1) và số lượt trả lời; 0 khi buổi chưa kết thúc.
    @Column(name = "reached_question", nullable = false)
    private int reachedQuestion;

    @Column(name = "answer_count", nullable = false)
    private int answerCount;

    @Column(name = "duration_seconds", nullable = false)
    private int durationSeconds;

    @Column(name = "entered_at")
    private Instant enteredAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    // Lúc báo cáo hoặc sổ tay soạn xong.
    @Column(name = "result_at")
    private Instant resultAt;

    public boolean isAnswered() {
        return answerCount > 0;
    }

    public boolean isFinished() {
        return isAnswered() && reachedQuestion >= questionCount;
    }
}
