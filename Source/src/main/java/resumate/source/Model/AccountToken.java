package resumate.source.Model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * Liên kết xác nhận đang chờ người dùng bấm. Mỗi người dùng chỉ có một liên kết cho mỗi loại,
 * dùng được một lần. Chỉ lưu mã băm nên lộ cơ sở dữ liệu cũng không lộ liên kết.
 */
@Entity
@Table(name = "account_tokens",
        uniqueConstraints = @UniqueConstraint(name = "uk_account_token_user_type", columnNames = {"user_id", "type"}))
@Getter
@Setter
@NoArgsConstructor
public class AccountToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private UserAccount user;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private AccountTokenType type;

    @Column(nullable = false, unique = true, length = 64)
    private String tokenHash;

    // Mật khẩu mới (đã băm) đang chờ xác nhận, chỉ dùng cho CHANGE_PASSWORD.
    private String newPasswordHash;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant expiresAt;
}
