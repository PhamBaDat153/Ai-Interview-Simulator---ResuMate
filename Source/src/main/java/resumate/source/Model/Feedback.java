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
 * Đánh giá của người dùng về một kết quả do AI tạo. Không gắn với tài khoản hay kết quả cụ thể.
 */
@Entity
@Table(name = "feedback", indexes = @Index(name = "idx_feedback_created", columnList = "created_at"))
@Getter
@Setter
@NoArgsConstructor
public class Feedback {

    public static final int MAX_TEXT_LENGTH = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 30)
    private FeedbackFeature feature;

    @Column(nullable = false)
    private boolean helpful;

    @Column(length = MAX_TEXT_LENGTH)
    private String message;

    // null khi còn chờ quản trị viên xem.
    @Column(name = "handled_at")
    private Instant handledAt;

    // Ghi chú nội bộ của quản trị viên.
    @Column(name = "admin_note", length = MAX_TEXT_LENGTH)
    private String adminNote;
}
