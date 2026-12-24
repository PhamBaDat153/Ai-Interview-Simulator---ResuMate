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
 * Một dòng nhật ký thao tác. Không có khóa ngoại tới users và lưu kèm email,
 * để nhật ký còn nguyên sau khi tài khoản bị xóa.
 */
@Entity
@Table(name = "audit_logs", indexes = @Index(name = "idx_audit_created", columnList = "created_at"))
@Getter
@Setter
@NoArgsConstructor
public class AuditLog {

    public static final int MAX_DETAIL_LENGTH = 255;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    // null khi khách (chưa đăng nhập) thực hiện.
    private Long userId;

    @Column(length = 254)
    private String userEmail;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 40)
    private AuditAction action;

    // Đối tượng của thao tác hoặc lý do thất bại. Không ghi mật khẩu hay nội dung CV vào đây.
    @Column(length = MAX_DETAIL_LENGTH)
    private String detail;

    @Column(nullable = false)
    private boolean success;

    @Column(length = 45)
    private String ipAddress;
}
