package resumate.source.Service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import resumate.source.DTO.RetentionDays;
import resumate.source.Model.UserAccount;
import resumate.source.Repository.AccountTokenRepository;
import resumate.source.Repository.AiCallRepository;
import resumate.source.Repository.AuditLogRepository;
import resumate.source.Repository.FeedbackRepository;
import resumate.source.Repository.InterviewStatRepository;
import resumate.source.Repository.CvEvaluationRecordRepository;
import resumate.source.Repository.InterviewRecordRepository;
import resumate.source.Repository.InterviewSessionRepository;
import resumate.source.Repository.UserAccountRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.function.ToIntFunction;

/**
 * Xóa dữ liệu cá nhân: khi người dùng yêu cầu, khi tài khoản bị xóa, và khi hết thời hạn lưu.
 */
@Service
public class PersonalDataService {

    private static final Logger log = LoggerFactory.getLogger(PersonalDataService.class);

    private final InterviewSessionRepository sessions;
    private final InterviewRecordRepository interviews;
    private final CvEvaluationRecordRepository evaluations;
    private final AuditLogRepository auditLogs;
    private final UserAccountRepository users;
    private final AccountTokenRepository tokens;
    private final AccountService accountService;
    private final CloudinaryStorage storage;
    private final OldRecruitingData oldRecruiting;
    private final PracticeService practice;
    private final AiCallRepository aiCalls;
    private final InterviewStatRepository interviewStats;
    private final FeedbackRepository feedback;
    private final TransactionTemplate transaction;
    private final Duration keepHistory;
    private final Duration keepAuditLog;
    private final Duration keepFeedback;
    private final Duration keepStats;

    public PersonalDataService(InterviewSessionRepository sessions,
                               InterviewRecordRepository interviews,
                               CvEvaluationRecordRepository evaluations,
                               AuditLogRepository auditLogs,
                               UserAccountRepository users,
                               AccountTokenRepository tokens,
                               AccountService accountService,
                               CloudinaryStorage storage,
                               OldRecruitingData oldRecruiting,
                               PracticeService practice,
                               AiCallRepository aiCalls,
                               InterviewStatRepository interviewStats,
                               FeedbackRepository feedback,
                               PlatformTransactionManager transactionManager,
                               @Value("${resumate.retention.history:180d}") Duration keepHistory,
                               @Value("${resumate.retention.audit-log:365d}") Duration keepAuditLog,
                               @Value("${resumate.retention.feedback:180d}") Duration keepFeedback,
                               @Value("${resumate.retention.stats:365d}") Duration keepStats) {
        this.sessions = sessions;
        this.interviews = interviews;
        this.evaluations = evaluations;
        this.auditLogs = auditLogs;
        this.users = users;
        this.tokens = tokens;
        this.accountService = accountService;
        this.storage = storage;
        this.oldRecruiting = oldRecruiting;
        this.practice = practice;
        this.aiCalls = aiCalls;
        this.interviewStats = interviewStats;
        this.feedback = feedback;
        this.transaction = new TransactionTemplate(transactionManager);
        this.keepHistory = keepHistory;
        this.keepAuditLog = keepAuditLog;
        this.keepFeedback = keepFeedback;
        this.keepStats = keepStats;
    }

    public RetentionDays retention() {
        return new RetentionDays(keepHistory.toDays(), keepAuditLog.toDays(), keepFeedback.toDays(), keepStats.toDays());
    }

    /**
     * Xóa tài khoản cùng lịch sử, ảnh và CV. Nhật ký thao tác được giữ tới khi hết hạn.
     */
    public void deleteAccount(UserAccount account) {
        Long userId = account.getId();
        accountService.endSessions(userId);

        transaction.executeWithoutResult(status -> {
            tokens.removeAllOf(userId);
            deleteUserData(userId);
            oldRecruiting.deleteCompanyOf(userId);
            users.deleteById(userId);
        });

        storage.deleteAvatar(account.getAvatarPublicId());
        storage.deleteCv(account.getCvPublicId());
    }

    /**
     * Lịch sử phỏng vấn, đánh giá CV và hồ sơ luyện tập. Tài khoản được giữ lại.
     */
    @Transactional
    public void deleteUserData(Long userId) {
        // Xóa khỏi bộ nhớ trước để buổi đang diễn ra không bị lưu lại vào lịch sử.
        sessions.findAll().stream()
                .filter(session -> userId.equals(session.getOwnerUserId()))
                .forEach(session -> sessions.deleteById(session.getId()));

        oldRecruiting.deleteCandidateDataOf(userId);
        interviews.removeAllOf(userId);
        evaluations.removeAllOf(userId);
        practice.deleteAllOf(userId);
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Ho_Chi_Minh")
    public void removeExpiredData() {
        int historyCount = removeOlder(keepHistory, interviews::removeCreatedBefore)
                + removeOlder(keepHistory, evaluations::removeCreatedBefore);
        int logCount = removeOlder(keepAuditLog, auditLogs::removeCreatedBefore);

        int feedbackCount = removeOlder(keepFeedback, feedback::removeCreatedBefore);
        int statCount = removeOlder(keepStats, aiCalls::removeCreatedBefore)
                + removeOlder(keepStats, interviewStats::removeCreatedBefore);

        if (historyCount + logCount + feedbackCount + statCount > 0) {
            log.info("Đã xóa dữ liệu quá thời hạn lưu: {} mục lịch sử, {} dòng nhật ký, {} phản hồi, {} dòng số liệu",
                    historyCount, logCount, feedbackCount, statCount);
        }
    }

    private static int removeOlder(Duration keep, ToIntFunction<Instant> remove) {
        return keep.isZero() ? 0 : remove.applyAsInt(Instant.now().minus(keep));
    }
}
