package resumate.source.Model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Một việc người dùng muốn luyện thêm, tự ghi hoặc lưu từ sổ tay và báo cáo.
 */
@Entity
@Table(name = "practice_points",
        indexes = @Index(name = "idx_practice_point_user", columnList = "user_id"))
@Getter
@Setter
@NoArgsConstructor
public class PracticePoint {

    public static final int MAX_LENGTH = 300;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private UserAccount user;

    @Column(nullable = false, length = MAX_LENGTH)
    private String content;

    // Đã ổn: vẫn giữ lại nhưng không đưa vào buổi tập nữa.
    @Column(nullable = false)
    private boolean mastered;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
