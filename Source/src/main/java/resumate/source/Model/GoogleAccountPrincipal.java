package resumate.source.Model;

import lombok.Getter;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

/**
 * Người dùng đăng nhập bằng Google.
 */
@Getter
public class GoogleAccountPrincipal extends DefaultOidcUser implements AccountPrincipal {

    private final Long userId;

    public GoogleAccountPrincipal(UserAccount account, OidcUser googleUser) {
        super(AccountPrincipal.authorities(account), googleUser.getIdToken(), googleUser.getUserInfo());
        this.userId = account.getId();
    }
}
