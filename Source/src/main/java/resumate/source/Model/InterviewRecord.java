package resumate.source.Model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.hibernate.Length;

import java.time.Instant;

/**
 * Một buổi phỏng vấn đã kết thúc trong lịch sử của người dùng.
 * Các cột riêng dùng cho trang danh sách; toàn bộ buổi phỏng vấn nằm trong snapshot (JSON).
 */
@Entity
@Table(name = "interview_records",
        indexes = @Index(name = "idx_interview_user_created", columnList = "user_id, created_at"))
@Getter
@Setter
@NoArgsConstructor
public class InterviewRecord {

    // Trùng với ID của InterviewSession.
    @Id
    @Column(length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private UserAccount user;

    @Column(nullable = false)
    private String position;

    @Column(nullable = false)
    private String detail;

    // null khi chưa có báo cáo.
    private Integer score;

    // null ở các buổi lưu trước khi có chế độ luyện tập.
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 20)
    private InterviewStyle style;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(nullable = false, length = Length.LONG32)
    private String snapshot;
}
