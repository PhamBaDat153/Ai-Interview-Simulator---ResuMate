package resumate.source.Model;

import lombok.Getter;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;

/**
 * Người dùng đăng nhập bằng email và mật khẩu.
 */
@Getter
public class LocalAccountPrincipal extends User implements AccountPrincipal {

    private final Long userId;

    public LocalAccountPrincipal(UserAccount account) {
        super(account.getEmail(), account.getPasswordHash(), account.isEmailVerified(), true, true, true,
                AuthorityUtils.createAuthorityList("ROLE_USER"));
        this.userId = account.getId();
    }
}
