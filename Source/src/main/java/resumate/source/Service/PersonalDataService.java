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
import resumate.source.Model.JobPosting;
import resumate.source.Model.UserAccount;
import resumate.source.Repository.AccountTokenRepository;
import resumate.source.Repository.AuditLogRepository;
import resumate.source.Repository.CandidateCvRepository;
import resumate.source.Repository.CompanyRepository;
import resumate.source.Repository.CvEvaluationRecordRepository;
import resumate.source.Repository.InterviewRecordRepository;
import resumate.source.Repository.InterviewSessionRepository;
import resumate.source.Repository.JobApplicationRepository;
import resumate.source.Repository.JobPostingRepository;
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
    private final CandidateCvRepository cvs;
    private final JobApplicationRepository applications;
    private final CompanyRepository companies;
    private final JobPostingRepository jobs;
    private final JobIndexService indexService;
    private final AuditLogRepository auditLogs;
    private final UserAccountRepository users;
    private final AccountTokenRepository tokens;
    private final AccountService accountService;
    private final CloudinaryStorage storage;
    private final TransactionTemplate transaction;
    private final Duration keepCvs;
    private final Duration keepDeclined;
    private final Duration keepHistory;
    private final Duration keepAuditLog;

    public PersonalDataService(InterviewSessionRepository sessions,
                               InterviewRecordRepository interviews,
                               CvEvaluationRecordRepository evaluations,
                               CandidateCvRepository cvs,
                               JobApplicationRepository applications,
                               CompanyRepository companies,
                               JobPostingRepository jobs,
                               JobIndexService indexService,
                               AuditLogRepository auditLogs,
                               UserAccountRepository users,
                               AccountTokenRepository tokens,
                               AccountService accountService,
                               CloudinaryStorage storage,
                               PlatformTransactionManager transactionManager,
                               @Value("${resumate.retention.cvs:365d}") Duration keepCvs,
                               @Value("${resumate.retention.declined:30d}") Duration keepDeclined,
                               @Value("${resumate.retention.history:180d}") Duration keepHistory,
                               @Value("${resumate.retention.audit-log:365d}") Duration keepAuditLog) {
        this.sessions = sessions;
        this.interviews = interviews;
        this.evaluations = evaluations;
        this.cvs = cvs;
        this.applications = applications;
        this.companies = companies;
        this.jobs = jobs;
        this.indexService = indexService;
        this.auditLogs = auditLogs;
        this.users = users;
        this.tokens = tokens;
        this.accountService = accountService;
        this.storage = storage;
        this.transaction = new TransactionTemplate(transactionManager);
        this.keepCvs = keepCvs;
        this.keepDeclined = keepDeclined;
        this.keepHistory = keepHistory;
        this.keepAuditLog = keepAuditLog;
    }

    public RetentionDays retention() {
        return new RetentionDays(keepCvs.toDays(), keepDeclined.toDays(), keepHistory.toDays(), keepAuditLog.toDays());
    }

    /**
     * Xóa tài khoản cùng lịch sử, ảnh, CV, hồ sơ ứng tuyển và công ty (nếu có). Nhật ký thao tác được giữ tới khi hết hạn.
     */
    public void deleteAccount(UserAccount account) {
        Long userId = account.getId();
        accountService.endSessions(userId);

        transaction.executeWithoutResult(status -> {
            tokens.removeAllOf(userId);
            deleteCandidateData(userId);
            deleteCompanyData(userId);
            users.deleteById(userId);
        });

        storage.deleteAvatar(account.getAvatarPublicId());
        storage.deleteCv(account.getCvPublicId());
    }

    /**
     * CV tìm việc, hồ sơ ứng tuyển, lịch sử phỏng vấn và đánh giá CV. Tài khoản và công ty được giữ lại.
     */
    @Transactional
    public void deleteCandidateData(Long userId) {
        // Xóa khỏi bộ nhớ trước để buổi đang diễn ra không bị lưu lại vào lịch sử.
        sessions.findAll().stream()
                .filter(session -> userId.equals(session.getOwnerUserId()))
                .forEach(session -> sessions.deleteById(session.getId()));

        applications.removeAllOf(userId);
        cvs.removeAllOf(userId);
        interviews.removeAllOf(userId);
        evaluations.removeAllOf(userId);
    }

    /**
     * Công ty, mọi tin của công ty và hồ sơ ứng tuyển vào các tin đó.
     */
    @Transactional
    public void deleteCompanyData(Long userId) {
        companies.findByOwnerId(userId).ifPresent(company -> {
            for (JobPosting job : jobs.findByCompanyIdOrderByUpdatedAtDesc(company.getId())) {
                applications.removeAllOfJob(job.getId());
                jobs.delete(job);
                indexService.enqueue(job.getId());
            }

            companies.delete(company);
        });
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Ho_Chi_Minh")
    public void removeExpiredData() {
        int cvCount = removeOlder(keepCvs, cvs::removeUpdatedBefore);
        int applicationCount = removeOlder(keepCvs, applications::removeUpdatedBefore)
                + removeOlder(keepDeclined, applications::removeDeclinedBefore);
        int historyCount = removeOlder(keepHistory, interviews::removeCreatedBefore)
                + removeOlder(keepHistory, evaluations::removeCreatedBefore);
        int logCount = removeOlder(keepAuditLog, auditLogs::removeCreatedBefore);

        if (cvCount + applicationCount + historyCount + logCount > 0) {
            log.info("Đã xóa dữ liệu quá thời hạn lưu: {} CV, {} hồ sơ ứng tuyển, {} mục lịch sử, {} dòng nhật ký",
                    cvCount, applicationCount, historyCount, logCount);
        }
    }

    private static int removeOlder(Duration keep, ToIntFunction<Instant> remove) {
        return keep.isZero() ? 0 : remove.applyAsInt(Instant.now().minus(keep));
    }
}
