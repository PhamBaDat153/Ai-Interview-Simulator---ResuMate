package resumate.source.Service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.DTO.RegisterRequest;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.AccountToken;
import resumate.source.Model.AccountTokenType;
import resumate.source.Model.LocalAccountPrincipal;
import resumate.source.Model.RoleName;
import resumate.source.Model.UserAccount;
import resumate.source.Repository.AccountTokenRepository;
import resumate.source.Repository.RoleRepository;
import resumate.source.Repository.UserAccountRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Đăng ký, đăng nhập bằng mật khẩu, và các thao tác phải xác nhận qua email:
 * xác nhận email, đặt lại mật khẩu, đổi mật khẩu.
 */
@Service
public class AccountService implements UserDetailsService {

    static final int MIN_PASSWORD_LENGTH = 8;
    // BCrypt chỉ dùng 72 byte đầu của mật khẩu.
    static final int MAX_PASSWORD_BYTES = 72;
    static final int MAX_NAME_LENGTH = 80;
    static final int MAX_EMAIL_LENGTH = 254;

    private static final Duration RESEND_DELAY = Duration.ofMinutes(1);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern EMAIL = Pattern.compile("[^\\s@]+@[^\\s@]+\\.[^\\s@]+");

    private final UserAccountRepository users;
    private final AccountTokenRepository tokens;
    private final RoleRepository roles;
    private final AccountMailService mailService;
    private final PasswordEncoder passwordEncoder;
    private final SessionRegistry sessionRegistry;
    private final String adminEmail;

    public AccountService(UserAccountRepository users,
                          AccountTokenRepository tokens,
                          RoleRepository roles,
                          AccountMailService mailService,
                          PasswordEncoder passwordEncoder,
                          SessionRegistry sessionRegistry,
                          @Value("${resumate.admin-email:}") String adminEmail) {
        this.users = users;
        this.tokens = tokens;
        this.roles = roles;
        this.mailService = mailService;
        this.passwordEncoder = passwordEncoder;
        this.sessionRegistry = sessionRegistry;
        this.adminEmail = normalizeEmail(adminEmail);
    }

    public Optional<UserAccount> find(Long userId) {
        return users.findById(userId);
    }

    // ===================== Đăng ký =====================

    /**
     * Tạo tài khoản mới và gửi email xác nhận; dữ liệu không hợp lệ thì ném IllegalArgumentException kèm thông báo cho người dùng.
     */
    public UserAccount register(RegisterRequest request) {

        String name = request.getDisplayName() == null ? "" : request.getDisplayName().trim();
        String email = normalizeEmail(request.getEmail());
        String password = request.getPassword();

        require(!name.isEmpty(), "Vui lòng nhập tên của bạn");
        require(name.length() <= MAX_NAME_LENGTH, "Tên tối đa " + MAX_NAME_LENGTH + " ký tự");
        require(email.length() <= MAX_EMAIL_LENGTH && EMAIL.matcher(email).matches(), "Email không hợp lệ");
        requireValidPassword(password, request.getConfirmPassword());
        require(!users.existsByEmail(email), "Email này đã được đăng ký");

        UserAccount account = new UserAccount();
        account.setDisplayName(name);
        account.setEmail(email);
        account.setPasswordHash(passwordEncoder.encode(password));
        account.getRoles().add(roles.findByName(RoleName.USER).orElseThrow());
        account.setCreatedAt(Instant.now());

        try {
            users.saveAndFlush(account);
        } catch (DataIntegrityViolationException exception) {
            // Hai yêu cầu đăng ký cùng email gửi đồng thời.
            throw new IllegalArgumentException("Email này đã được đăng ký", exception);
        }

        sendLink(account, AccountTokenType.VERIFY_EMAIL, null);
        return account;
    }

    /**
     * Không báo cho người gọi biết email có tồn tại hay không.
     */
    public void resendVerification(String email) {
        users.findByEmail(normalizeEmail(email))
                .filter(account -> !account.isEmailVerified())
                .ifPresent(account -> sendLink(account, AccountTokenType.VERIFY_EMAIL, null));
    }

    @Transactional
    public UserAccount verifyEmail(String token) {
        UserAccount account = use(token, AccountTokenType.VERIFY_EMAIL).getUser();
        account.setEmailVerified(true);
        makeAdminIfConfigured(account);
        return account;
    }

    /**
     * Quản trị viên đầu tiên: tài khoản dùng email trong ADMIN_EMAIL, và chỉ sau khi email đó đã được xác nhận.
     */
    @Transactional
    @EventListener(ApplicationReadyEvent.class)
    public void grantConfiguredAdmin() {
        users.findByEmail(adminEmail).filter(UserAccount::isEmailVerified).ifPresent(this::makeAdminIfConfigured);
    }

    private void makeAdminIfConfigured(UserAccount account) {
        if (account.getEmail().equals(adminEmail) && !account.isAdmin()) {
            account.getRoles().add(roles.findByName(RoleName.ADMIN).orElseThrow());
        }
    }

    // ===================== Mật khẩu =====================

    /**
     * Quên mật khẩu. Không báo cho người gọi biết email có tồn tại hay không.
     * Tài khoản Google cũng dùng được để tạo thêm mật khẩu.
     */
    public void requestPasswordReset(String email) {
        users.findByEmail(normalizeEmail(email))
                .ifPresent(account -> sendLink(account, AccountTokenType.RESET_PASSWORD, null));
    }

    @Transactional
    public UserAccount resetPassword(String token, String password, String confirmPassword) {
        requireValidPassword(password, confirmPassword);

        UserAccount account = use(token, AccountTokenType.RESET_PASSWORD).getUser();
        // Bấm được liên kết trong email tức là người dùng sở hữu email này.
        account.setEmailVerified(true);
        replacePassword(account, passwordEncoder.encode(password));
        return account;
    }

    /**
     * Đổi mật khẩu khi đang đăng nhập. Mật khẩu mới chỉ có hiệu lực sau khi bấm liên kết trong email.
     */
    public void requestPasswordChange(Long userId, String currentPassword, String password, String confirmPassword) {
        UserAccount account = users.findById(userId).orElseThrow();

        require(account.getPasswordHash() != null && currentPassword != null
                && passwordEncoder.matches(currentPassword, account.getPasswordHash()), "Mật khẩu hiện tại không đúng");
        requireValidPassword(password, confirmPassword);
        require(sendLink(account, AccountTokenType.CHANGE_PASSWORD, passwordEncoder.encode(password)),
                "Bạn vừa yêu cầu đổi mật khẩu. Hãy đợi một phút rồi thử lại.");
    }

    @Transactional
    public UserAccount confirmPasswordChange(String token) {
        AccountToken used = use(token, AccountTokenType.CHANGE_PASSWORD);
        replacePassword(used.getUser(), used.getNewPasswordHash());
        return used.getUser();
    }

    private void replacePassword(UserAccount account, String passwordHash) {
        account.setPasswordHash(passwordHash);
        // Các liên kết còn lại và mọi phiên đăng nhập cũ đều hết hiệu lực.
        tokens.removeAllOf(account.getId());
        endSessions(account.getId());
    }

    /**
     * Đăng xuất người dùng khỏi mọi thiết bị.
     */
    public void endSessions(Long userId) {
        sessionRegistry.getAllPrincipals().stream()
                .flatMap(principal -> sessionRegistry.getAllSessions(principal, false).stream())
                .filter(session -> session.getPrincipal() instanceof AccountPrincipal user
                        && user.getUserId().equals(userId))
                .forEach(SessionInformation::expireNow);
    }

    // ===================== Liên kết xác nhận =====================

    public boolean isUsable(String token, AccountTokenType type) {
        return findToken(token, type).isPresent();
    }

    /**
     * Gửi liên kết mới, thay cho liên kết cũ cùng loại.
     * Trả về false nếu vừa gửi trong vòng một phút (tránh bị lợi dụng để gửi thư rác).
     */
    private boolean sendLink(UserAccount account, AccountTokenType type, String newPasswordHash) {
        Instant now = Instant.now();
        AccountToken token = tokens.findByUserIdAndType(account.getId(), type).orElseGet(AccountToken::new);

        if (token.getId() != null && token.getCreatedAt().isAfter(now.minus(RESEND_DELAY))) {
            return false;
        }

        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String value = Base64.getUrlEncoder().withoutPadding().encodeToString(random);

        token.setUser(account);
        token.setType(type);
        token.setTokenHash(hash(value));
        token.setNewPasswordHash(newPasswordHash);
        token.setCreatedAt(now);
        token.setExpiresAt(now.plus(type.getValidity()));

        try {
            tokens.saveAndFlush(token);
        } catch (DataIntegrityViolationException exception) {
            // Hai yêu cầu gửi đồng thời: chỉ một yêu cầu được gửi email.
            return false;
        }

        mailService.sendLink(account.getEmail(), account.getDisplayName(), type, value);
        return true;
    }

    /**
     * Mỗi liên kết chỉ dùng được một lần.
     */
    private AccountToken use(String value, AccountTokenType type) {
        return findToken(value, type)
                .filter(token -> tokens.remove(token.getId()) == 1)
                .orElseThrow(() -> new IllegalArgumentException("Liên kết đã hết hạn hoặc đã được sử dụng"));
    }

    private Optional<AccountToken> findToken(String value, AccountTokenType type) {
        return value == null
                ? Optional.empty()
                : tokens.findByTokenHashAndTypeAndExpiresAtAfter(hash(value), type, Instant.now());
    }

    @Scheduled(initialDelayString = "PT1H", fixedDelayString = "PT1H")
    public void removeExpiredTokens() {
        tokens.removeExpired(Instant.now());
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    // ===================== Đăng nhập =====================

    @Override
    public UserDetails loadUserByUsername(String email) {
        return users.findByEmail(normalizeEmail(email))
                // Tài khoản Google không có mật khẩu nên không đăng nhập được bằng form.
                .filter(account -> account.getPasswordHash() != null)
                .map(LocalAccountPrincipal::new)
                .orElseThrow(() -> new UsernameNotFoundException("Không tìm thấy tài khoản"));
    }

    static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static void requireValidPassword(String password, String confirmPassword) {
        require(password != null && password.length() >= MIN_PASSWORD_LENGTH,
                "Mật khẩu cần ít nhất " + MIN_PASSWORD_LENGTH + " ký tự");
        require(password.getBytes(StandardCharsets.UTF_8).length <= MAX_PASSWORD_BYTES, "Mật khẩu quá dài");
        require(password.equals(confirmPassword), "Mật khẩu nhập lại không khớp");
    }

    static void require(boolean valid, String message) {
        if (!valid) {
            throw new IllegalArgumentException(message);
        }
    }
}
