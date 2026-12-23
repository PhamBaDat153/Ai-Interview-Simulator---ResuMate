package resumate.source.DTO;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * Dữ liệu form đăng ký tài khoản.
 */
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Data
public class RegisterRequest {
    private String displayName;
    private String email;
    @ToString.Exclude
    private String password;
    @ToString.Exclude
    private String confirmPassword;
}
