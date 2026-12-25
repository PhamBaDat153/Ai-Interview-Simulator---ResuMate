package resumate.source.Model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.Length;

import java.time.Instant;
import java.util.List;

/**
 * Câu trả lời người dùng giữ lại từ sổ tay để ôn. Là bản sao riêng nên còn nguyên khi lịch sử hết hạn.
 */
@Entity
@Table(name = "saved_answers", uniqueConstraints = @UniqueConstraint(
        name = "uk_saved_answer_source", columnNames = {"user_id", "interview_id", "question_id"}))
@Getter
@Setter
@NoArgsConstructor
public class SavedAnswer {

    public static final int MAX_ANSWER_LENGTH = 5000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private UserAccount user;

    // Nguồn, để không lưu trùng. Không có khóa ngoại vì buổi tập có thể đã bị xóa.
    @Column(name = "interview_id", nullable = false, length = 36)
    private String interviewId;

    @Column(name = "question_id", nullable = false, length = 20)
    private String questionId;

    // Vị trí của buổi tập.
    @Column(name = "job_position", nullable = false)
    private String position;

    @Column(nullable = false, length = Length.LONG32)
    private String question;

    @Column(nullable = false, length = Length.LONG32)
    private String answer;

    // Mỗi dòng là một bước.
    @Column(length = Length.LONG32)
    private String outline;

    @Column(length = Length.LONG32)
    private String takeaway;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public List<String> getOutlineSteps() {
        return outline == null ? List.of() : outline.lines().toList();
    }
}
