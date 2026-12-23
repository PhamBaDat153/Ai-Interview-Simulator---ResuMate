package resumate.source.Model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import org.hibernate.annotations.ColumnDefault;

import java.time.Instant;

/**
 * Tài khoản người dùng: đăng ký bằng email + mật khẩu, hoặc đăng nhập bằng Google.
 */
@Entity
@Table(name = "users")
@Getter
@Setter
@NoArgsConstructor
public class UserAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Luôn lưu chữ thường.
    @Column(nullable = false, unique = true, length = 254)
    private String email;

    @Column(nullable = false, length = 80)
    private String displayName;

    // Mật khẩu đã băm; null với tài khoản Google.
    private String passwordHash;

    // Mã người dùng của Google (claim "sub"); null với tài khoản dùng mật khẩu.
    @Column(unique = true)
    private String googleSubject;

    // Đăng nhập bằng mật khẩu chỉ được khi email đã xác nhận.
    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean emailVerified;

    @Column(length = 20)
    private String phone;

    @Column(length = 120)
    private String desiredPosition;

    // Ảnh trên Cloudinary, hoặc ảnh của Google (khi đó avatarPublicId là null).
    @Column(length = 1000)
    private String avatarUrl;

    private String avatarPublicId;

    // CV mặc định trên Cloudinary; null nếu chưa có.
    private String cvPublicId;

    private String cvFileName;

    private Instant cvUploadedAt;

    @Column(nullable = false)
    private Instant createdAt;
}
