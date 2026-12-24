package resumate.source.Service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import resumate.source.DTO.AdminOverview;
import resumate.source.DTO.AdminUserItem;
import resumate.source.DTO.UserFilter;
import resumate.source.Model.RoleName;
import resumate.source.Model.UserAccount;
import resumate.source.Repository.AccountTokenRepository;
import resumate.source.Repository.CvEvaluationRecordRepository;
import resumate.source.Repository.InterviewRecordRepository;
import resumate.source.Repository.InterviewSessionRepository;
import resumate.source.Repository.RoleRepository;
import resumate.source.Repository.UserAccountRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

import static resumate.source.Service.AccountService.require;

/**
 * Quản lý người dùng. Quản trị viên không tự khóa, tự gỡ quyền hay tự xóa mình được,
 * nên hệ thống luôn còn ít nhất một quản trị viên.
 */
@Service
public class AdminService {

    private static final int PAGE_SIZE = 20;

    private final UserAccountRepository users;
    private final RoleRepository roles;
    private final AccountTokenRepository tokens;
    private final InterviewRecordRepository interviews;
    private final CvEvaluationRecordRepository evaluations;
    private final InterviewSessionRepository sessions;
    private final AccountService accountService;
    private final CloudinaryStorage storage;
    private final TransactionTemplate transaction;

    public AdminService(UserAccountRepository users,
                        RoleRepository roles,
                        AccountTokenRepository tokens,
                        InterviewRecordRepository interviews,
                        CvEvaluationRecordRepository evaluations,
                        InterviewSessionRepository sessions,
                        AccountService accountService,
                        CloudinaryStorage storage,
                        PlatformTransactionManager transactionManager) {
        this.users = users;
        this.roles = roles;
        this.tokens = tokens;
        this.interviews = interviews;
        this.evaluations = evaluations;
        this.sessions = sessions;
        this.accountService = accountService;
        this.storage = storage;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public AdminOverview overview() {
        return new AdminOverview(users.count(), users.countByCreatedAtAfter(Instant.now().minus(Duration.ofDays(7))),
                users.countByLockedTrue(), interviews.count(), evaluations.count());
    }

    public Page<AdminUserItem> search(String text, UserFilter filter, int page) {
        return users.search(text.trim().toLowerCase(Locale.ROOT),
                        filter == UserFilter.ADMIN, filter == UserFilter.LOCKED, filter == UserFilter.UNVERIFIED,
                        PageRequest.of(Math.max(page, 0), PAGE_SIZE))
                .map(AdminUserItem::of);
    }

    public AdminUserItem find(Long userId) {
        return AdminUserItem.of(account(userId));
    }

    public long countInterviews(Long userId) {
        return interviews.countByUserId(userId);
    }

    public long countEvaluations(Long userId) {
        return evaluations.countByUserId(userId);
    }

    public void setLocked(Long adminId, Long userId, boolean locked) {
        require(!locked || !adminId.equals(userId), "Bạn không thể tự khóa tài khoản của mình");

        UserAccount account = account(userId);
        account.setLocked(locked);
        users.save(account);

        if (locked) {
            accountService.endSessions(userId);
        }
    }

    public void setAdmin(Long adminId, Long userId, boolean admin) {
        require(admin || !adminId.equals(userId), "Bạn không thể tự gỡ quyền quản trị của mình");

        UserAccount account = account(userId);

        if (account.isAdmin() == admin) {
            return;
        }

        if (admin) {
            account.getRoles().add(roles.findByName(RoleName.ADMIN).orElseThrow());
        } else {
            account.getRoles().removeIf(role -> role.getName() == RoleName.ADMIN);
        }

        users.save(account);
        // Quyền được đọc lúc đăng nhập nên phải đăng nhập lại.
        accountService.endSessions(userId);
    }

    /**
     * Xóa tài khoản cùng lịch sử, ảnh và CV. Nhật ký thao tác được giữ lại.
     */
    public void delete(Long adminId, Long userId) {
        require(!adminId.equals(userId), "Bạn không thể tự xóa tài khoản của mình");

        UserAccount account = account(userId);
        accountService.endSessions(userId);
        // Xóa khỏi bộ nhớ trước để buổi đang diễn ra không bị lưu lại vào lịch sử.
        sessions.findAll().stream()
                .filter(session -> userId.equals(session.getOwnerUserId()))
                .forEach(session -> sessions.deleteById(session.getId()));

        transaction.executeWithoutResult(status -> {
            tokens.removeAllOf(userId);
            interviews.removeAllOf(userId);
            evaluations.removeAllOf(userId);
            users.deleteById(userId);
        });

        storage.deleteAvatar(account.getAvatarPublicId());
        storage.deleteCv(account.getCvPublicId());
    }

    private UserAccount account(Long userId) {
        return users.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("Tài khoản không tồn tại hoặc đã bị xóa"));
    }
}
