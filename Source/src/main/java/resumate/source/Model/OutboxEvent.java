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
 * Tin tuyển dụng cần đồng bộ sang chỉ mục tìm kiếm, ghi cùng transaction với thay đổi của tin.
 * Chỉ ghi mã tin: lúc gửi mới đọc trạng thái hiện tại, nên gửi lại hoặc gửi sai thứ tự vẫn đúng.
 */
@Entity
@Table(name = "outbox_events", indexes =
        @Index(name = "idx_outbox_status_next", columnList = "status, next_attempt_at"))
@Getter
@Setter
@NoArgsConstructor
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Không có khóa ngoại vì tin có thể đã bị xóa.
    @Column(nullable = false)
    private Long jobId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 10)
    private OutboxStatus status = OutboxStatus.PENDING;

    @Column(nullable = false)
    private int attempts;

    @Column(nullable = false)
    private Instant nextAttemptAt;

    @Column(length = 255)
    private String lastError;

    @Column(nullable = false)
    private Instant createdAt;
}
