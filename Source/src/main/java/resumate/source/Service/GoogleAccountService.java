package resumate.source.Service;

import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;
import resumate.source.Model.GoogleAccountPrincipal;
import resumate.source.Model.RoleName;
import resumate.source.Model.UserAccount;
import resumate.source.Repository.AccountTokenRepository;
import resumate.source.Repository.RoleRepository;
import resumate.source.Repository.UserAccountRepository;

import java.time.Instant;

/**
 * Đổi người dùng Google thành tài khoản ResuMate. Lần đầu đăng nhập thì tạo tài khoản mới,
 * hoặc liên kết với tài khoản mật khẩu cùng email đã xác nhận.
 */
@Service
public class GoogleAccountService implements OAuth2UserService<OidcUserRequest, OidcUser> {

    public static final String EMAIL_TAKEN = "email_taken";
    public static final String EMAIL_UNVERIFIED = "email_unverified";
    public static final String ACCOUNT_LOCKED = "account_locked";

    private final OidcUserService googleUsers = new OidcUserService();
    private final UserAccountRepository users;
    private final AccountTokenRepository tokens;
    private final RoleRepository roles;

    public GoogleAccountService(UserAccountRepository users, AccountTokenRepository tokens, RoleRepository roles) {
        this.users = users;
        this.tokens = tokens;
        this.roles = roles;
    }

    @Override
    public OidcUser loadUser(OidcUserRequest request) {
        OidcUser googleUser = googleUsers.loadUser(request);
        return new GoogleAccountPrincipal(findOrCreate(googleUser), googleUser);
    }

    UserAccount findOrCreate(OidcUser googleUser) {
        UserAccount account = users.findByGoogleSubject(googleUser.getSubject())
                .orElseGet(() -> linkOrCreate(googleUser));

        if (account.isLocked()) {
            throw new OAuth2AuthenticationException(ACCOUNT_LOCKED);
        }

        return account;
    }

    private UserAccount linkOrCreate(OidcUser googleUser) {

        String email = AccountService.normalizeEmail(googleUser.getEmail());

        if (email.isEmpty() || !Boolean.TRUE.equals(googleUser.getEmailVerified())) {
            throw new OAuth2AuthenticationException(EMAIL_UNVERIFIED);
        }

        UserAccount account = users.findByEmail(email).orElseGet(UserAccount::new);

        if (account.getGoogleSubject() != null) {
            throw new OAuth2AuthenticationException(EMAIL_TAKEN);
        }

        // Tài khoản mới, hoặc tài khoản đăng ký bằng mật khẩu nhưng chưa ai xác nhận email.
        // Trường hợp sau có thể do người khác đăng ký trước, nên bỏ mật khẩu và tên đã nhập.
        if (!account.isEmailVerified()) {
            if (account.getId() != null) {
                tokens.removeAllOf(account.getId());
            } else {
                account.setCreatedAt(Instant.now());
                account.getRoles().add(roles.findByName(RoleName.USER).orElseThrow());
            }

            account.setEmail(email);
            account.setDisplayName(displayName(googleUser, email));
            account.setPasswordHash(null);
            account.setEmailVerified(true);
        }

        if (account.getAvatarUrl() == null) {
            account.setAvatarUrl(googleUser.getPicture());
        }

        account.setGoogleSubject(googleUser.getSubject());
        return users.saveAndFlush(account);
    }

    private String displayName(OidcUser googleUser, String email) {
        String name = googleUser.getFullName() == null || googleUser.getFullName().isBlank()
                ? email.substring(0, email.indexOf('@'))
                : googleUser.getFullName().trim();

        return name.length() > AccountService.MAX_NAME_LENGTH
                ? name.substring(0, AccountService.MAX_NAME_LENGTH)
                : name;
    }
}
