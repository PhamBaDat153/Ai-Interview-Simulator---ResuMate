package resumate.source.Model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.ColumnDefault;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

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

    // Quản trị viên khóa tài khoản thì không đăng nhập được bằng cách nào.
    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean locked;

    // Cần ở mọi trang (menu, phân quyền) nên tải cùng tài khoản.
    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(name = "user_roles",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "role_id"))
    @BatchSize(size = 50)
    private Set<Role> roles = new HashSet<>();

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

    public boolean isAdmin() {
        return roles.stream().anyMatch(role -> role.getName() == RoleName.ADMIN);
    }
}
