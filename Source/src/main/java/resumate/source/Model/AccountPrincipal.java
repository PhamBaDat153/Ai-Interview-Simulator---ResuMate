package resumate.source.Model;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

/**
 * Người dùng đang đăng nhập, dùng chung cho đăng nhập bằng mật khẩu và Google.
 */
public interface AccountPrincipal {

    Long getUserId();

    /**
     * Quyền trong bảng roles, ví dụ ROLE_ADMIN. Đọc lúc đăng nhập nên đổi quyền thì phải đăng nhập lại.
     */
    static List<GrantedAuthority> authorities(UserAccount account) {
        return AuthorityUtils.createAuthorityList(account.getRoles().stream()
                .map(role -> "ROLE_" + role.getName())
                .toList());
    }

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
