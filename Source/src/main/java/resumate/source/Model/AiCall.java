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
 * Số liệu của một lần gọi AI. Không có người dùng và không có nội dung gửi đi hay nhận về.
 */
@Entity
@Table(name = "ai_calls", indexes = @Index(name = "idx_ai_call_created", columnList = "created_at"))
@Getter
@Setter
@NoArgsConstructor
public class AiCall {

    // Tên ghi cho mô hình chạy trên máy chủ của nhóm: không mất tiền theo token.
    public static final String LOCAL_MODEL = "local";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 30)
    private AiTask task;

    @Column(nullable = false, length = 80)
    private String model;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private AiOutcome outcome;

    @Column(name = "duration_ms", nullable = false)
    private int durationMs;

    // null khi nhà cung cấp không cho biết.
    @Column(name = "input_tokens")
    private Integer inputTokens;

    @Column(name = "output_tokens")
    private Integer outputTokens;
}
