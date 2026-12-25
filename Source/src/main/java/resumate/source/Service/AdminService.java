package resumate.source.Service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import resumate.source.DTO.AdminUserItem;
import resumate.source.DTO.UserFilter;
import resumate.source.Model.RoleName;
import resumate.source.Model.UserAccount;
import resumate.source.Model.AuditAction;
import resumate.source.Repository.AuditLogRepository;
import resumate.source.Repository.CvEvaluationRecordRepository;
import resumate.source.Repository.InterviewRecordRepository;
import resumate.source.Repository.RoleRepository;
import resumate.source.Repository.UserAccountRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
    private final InterviewRecordRepository interviews;
    private final CvEvaluationRecordRepository evaluations;
    private final PersonalDataService personalData;
    private final AccountService accountService;
    private final AuditLogRepository auditLogs;

    public AdminService(UserAccountRepository users,
                        RoleRepository roles,
                        InterviewRecordRepository interviews,
                        CvEvaluationRecordRepository evaluations,
                        PersonalDataService personalData,
                        AccountService accountService,
                        AuditLogRepository auditLogs) {
        this.users = users;
        this.roles = roles;
        this.interviews = interviews;
        this.evaluations = evaluations;
        this.personalData = personalData;
        this.accountService = accountService;
        this.auditLogs = auditLogs;
    }

    /**
     * Số lượt đánh giá CV và tạo buổi tập trong 30 ngày qua.
     */
    public long countAiUses(Long userId) {
        return auditLogs.countActions(userId, List.of(AuditAction.EVALUATE_CV, AuditAction.CREATE_INTERVIEW),
                Instant.now().minus(Duration.ofDays(30)));
    }

    public void endSessions(Long userId) {
        accountService.endSessions(account(userId).getId());
    }

    public void resendVerification(Long userId) {
        UserAccount account = account(userId);
        require(!account.isEmailVerified(), "Email này đã được xác nhận");
        accountService.resendVerification(account.getEmail());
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

        personalData.deleteAccount(account(userId));
    }

    private UserAccount account(Long userId) {
        return users.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("Tài khoản không tồn tại hoặc đã bị xóa"));
    }
}
