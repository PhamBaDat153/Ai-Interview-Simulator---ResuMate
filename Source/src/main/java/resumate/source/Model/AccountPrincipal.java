package resumate.source.Model;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

/**
 * Người dùng đang đăng nhập, dùng chung cho đăng nhập bằng mật khẩu và Google.
 */
public interface AccountPrincipal {

    Long getUserId();

    /**
     * Người dùng của request hiện tại, hoặc rỗng nếu chưa đăng nhập.
     */
    static Optional<AccountPrincipal> current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        return authentication != null && authentication.getPrincipal() instanceof AccountPrincipal principal
                ? Optional.of(principal)
                : Optional.empty();
    }
}
