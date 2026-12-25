package resumate.source.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import resumate.source.DTO.ApplicantItem;
import resumate.source.DTO.ApplicationItem;
import resumate.source.DTO.JobCard;
import resumate.source.DTO.JobIndexDocument;
import resumate.source.DTO.MatchView;
import resumate.source.DTO.RankedCandidatesResponse;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.ApplicationStatus;
import resumate.source.Model.AuditAction;
import resumate.source.Model.JobApplication;
import resumate.source.Model.JobPosting;
import resumate.source.Model.NotFoundException;
import resumate.source.Repository.AuditLogRepository;
import resumate.source.Repository.CandidateCvRepository;
import resumate.source.Repository.JobApplicationRepository;
import resumate.source.Repository.JobPostingRepository;
import resumate.source.Repository.UserAccountRepository;
import resumate.source.Service.ml.MlClient;
import resumate.source.Ultilities.VietnamTime;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static resumate.source.Service.AccountService.require;

/**
 * Ứng tuyển và xem xét hồ sơ. Điểm khớp chỉ để sắp xếp và tham khảo: hệ thống không ẩn, không loại hồ sơ nào.
 * Nhà tuyển dụng xem CV đã ẩn thông tin cá nhân; tên và email chỉ hiện khi hồ sơ được đưa vào vòng sau.
 */
@Service
public class JobApplicationService {

    private static final Logger log = LoggerFactory.getLogger(JobApplicationService.class);

    // Số hồ sơ tối đa đối chiếu trong một lần mở trang; phần còn lại được làm ở lần mở sau.
    private static final int MAX_RANKED = 50;

    private final JobApplicationRepository applications;
    private final JobPostingRepository jobs;
    private final CandidateCvRepository cvs;
    private final UserAccountRepository users;
    private final RecruiterJobService recruiterJobs;
    private final AuditLogRepository auditLogs;
    private final MlClient mlClient;
    private final ObjectMapper mapper;
    private final TransactionTemplate transaction;
    private final int maxViewsPerHour;

    public JobApplicationService(JobApplicationRepository applications,
                                 JobPostingRepository jobs,
                                 CandidateCvRepository cvs,
                                 UserAccountRepository users,
                                 RecruiterJobService recruiterJobs,
                                 AuditLogRepository auditLogs,
                                 MlClient mlClient,
                                 ObjectMapper mapper,
                                 PlatformTransactionManager transactionManager,
                                 @Value("${resumate.recruiter.max-profile-views-per-hour:100}") int maxViewsPerHour) {
        this.applications = applications;
        this.jobs = jobs;
        this.cvs = cvs;
        this.users = users;
        this.recruiterJobs = recruiterJobs;
        this.auditLogs = auditLogs;
        this.mlClient = mlClient;
        this.mapper = mapper;
        this.transaction = new TransactionTemplate(transactionManager);
        this.maxViewsPerHour = maxViewsPerHour;
    }

    // ===================== Ứng viên =====================

    @Transactional(readOnly = true)
    public List<ApplicationItem> ofCandidate(Long userId) {
        return applications.findByCandidateIdOrderByCreatedAtDesc(userId).stream()
                .map(item -> new ApplicationItem(item.getId(), JobCard.of(item.getJob()), item.getStatus(),
                        item.getJob().isActive(Instant.now()), VietnamTime.format(item.getCreatedAt())))
                .toList();
    }

    public Optional<ApplicationStatus> status(Long userId, Long jobId) {
        return applications.findByJobIdAndCandidateId(jobId, userId).map(JobApplication::getStatus);
    }

    @Transactional
    public void apply(Long userId, Long jobId, boolean consent) {
        require(consent, "Cần đồng ý gửi CV đã ẩn thông tin cá nhân cho nhà tuyển dụng");

        JobPosting job = jobs.findById(jobId).orElseThrow(() -> new NotFoundException("Tin tuyển dụng không tồn tại"));
        require(job.isActive(Instant.now()), "Tin này đã ngừng nhận hồ sơ");
        require(!job.isSynthetic(), "Đây là tin mô phỏng để thử nghiệm nên không nhận hồ sơ");
        require(!job.isOwnedBy(userId), "Bạn không thể ứng tuyển vào tin của chính công ty mình");

        String cv = cvs.findByUserId(userId)
                .orElseThrow(() -> new IllegalArgumentException("Bạn cần lưu CV tìm việc trước khi ứng tuyển"))
                .getScrubbedText();
        Instant now = Instant.now();
        JobApplication application = applications.findByJobIdAndCandidateId(jobId, userId).orElseGet(() -> {
            JobApplication created = new JobApplication();
            created.setJob(job);
            created.setCandidate(users.getReferenceById(userId));
            // Để khác SUBMITTED cho tới khi qua bước kiểm tra bên dưới.
            created.setStatus(ApplicationStatus.WITHDRAWN);
            return created;
        });
        require(application.getStatus() == ApplicationStatus.WITHDRAWN, "Bạn đã ứng tuyển vị trí này rồi");

        application.setStatus(ApplicationStatus.SUBMITTED);
        application.setCvText(cv);
        application.setMatchScore(null);
        application.setMatchSnapshot(null);
        application.setCreatedAt(now);
        application.setUpdatedAt(now);
        applications.save(application);
    }

    @Transactional
    public void withdraw(Long userId, Long applicationId) {
        JobApplication application = application(applicationId);

        if (!application.getCandidate().getId().equals(userId)) {
            throw new AccessDeniedException("Hồ sơ của người khác");
        }

        // Rút hồ sơ thì nhà tuyển dụng không còn xem được, nên xóa luôn bản sao CV.
        application.setStatus(ApplicationStatus.WITHDRAWN);
        application.setCvText("");
        application.setMatchScore(null);
        application.setMatchSnapshot(null);
        application.setUpdatedAt(Instant.now());
    }

    // ===================== Nhà tuyển dụng =====================

    /**
     * Hồ sơ của một tin, xếp theo mức khớp. Hồ sơ chưa đối chiếu được luôn nằm cuối nhưng vẫn hiện đủ.
     */
    public List<ApplicantItem> ofJob(Long userId, Long jobId) {
        transaction.executeWithoutResult(status -> recruiterJobs.owned(userId, jobId));
        rankOutdated(jobId);

        return transaction.execute(status -> submitted(jobId).stream()
                .map(this::view)
                .sorted(Comparator.comparing(ApplicantItem::matchScore, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList());
    }

    private List<JobApplication> submitted(Long jobId) {
        return applications.findByJobIdAndStatusNotOrderByCreatedAtAsc(jobId, ApplicationStatus.WITHDRAWN);
    }

    /**
     * Mỗi lần mở một hồ sơ được ghi vào nhật ký; mở quá nhiều trong một giờ thì bị chặn để tránh thu thập hồ sơ hàng loạt.
     */
    @Transactional(readOnly = true)
    public ApplicantItem applicant(Long userId, Long applicationId) {
        JobApplication application = ownedApplication(userId, applicationId);
        long views = auditLogs.countByUserIdAndActionAndSuccessTrueAndCreatedAtAfter(
                userId, AuditAction.VIEW_APPLICANT, Instant.now().minus(Duration.ofHours(1)));

        if (views >= maxViewsPerHour) {
            log.warn("Người dùng {} đã mở {} hồ sơ ứng viên trong một giờ", userId, views);
            throw new IllegalArgumentException("Bạn đã mở quá nhiều hồ sơ trong một giờ. Vui lòng thử lại sau.");
        }

        return view(application);
    }

    @Transactional
    public ApplicantItem decide(Long userId, Long applicationId, ApplicationStatus next) {
        require(next != null && next != ApplicationStatus.WITHDRAWN, "Trạng thái không hợp lệ");

        JobApplication application = ownedApplication(userId, applicationId);
        application.setStatus(next);
        application.setUpdatedAt(Instant.now());
        return view(application);
    }

    /**
     * Đối chiếu các hồ sơ chưa có kết quả, sau đó tới các hồ sơ do phiên bản mô hình cũ chấm.
     * Dịch vụ AI lỗi thì giữ nguyên, trang vẫn hiện danh sách hồ sơ.
     */
    private void rankOutdated(Long jobId) {
        try {
            String model = mlClient.stats().pipelineVersion();
            Map<String, String> candidates = new LinkedHashMap<>();
            JobIndexDocument document = transaction.execute(status -> {
                submitted(jobId).stream()
                        .filter(item -> item.getMatchSnapshot() == null || !Objects.equals(model, item.getMatchModel()))
                        .sorted(Comparator.comparing(item -> item.getMatchSnapshot() != null))
                        .limit(MAX_RANKED)
                        .forEach(item -> candidates.put(item.getId().toString(), item.getCvText()));
                // Tin nháp chưa có hạn thì cũng chưa thể có hồ sơ.
                return candidates.isEmpty() ? null : document(jobId);
            });

            if (candidates.isEmpty()) {
                return;
            }

            RankedCandidatesResponse response = mlClient.rank(document, candidates);

            transaction.executeWithoutResult(status -> {
                // Trong lúc chờ, tin có thể đã được sửa hoặc hồ sơ đã được rút.
                if (!document.equals(document(jobId))) {
                    return;
                }

                response.candidates().forEach(item -> applications.findById(Long.valueOf(item.candidateId()))
                        .filter(application -> application.getStatus() != ApplicationStatus.WITHDRAWN)
                        .ifPresent(application -> {
                            application.setMatchScore(MatchView.percent(item.score()));
                            application.setMatchSnapshot(json(item));
                            application.setMatchModel(response.pipelineVersion());
                        }));
            });
        } catch (AiServiceException exception) {
            log.warn("Chưa đối chiếu được hồ sơ của tin {}: {}", jobId, exception.getMessage());
        }
    }

    private JobIndexDocument document(Long jobId) {
        return JobIndexService.document(jobs.findById(jobId).orElseThrow());
    }

    private ApplicantItem view(JobApplication application) {
        boolean contactVisible = application.getStatus() == ApplicationStatus.SHORTLISTED;
        RankedCandidatesResponse.Item match = snapshot(application);

        return new ApplicantItem(application.getId(),
                contactVisible ? application.getCandidate().getDisplayName() : "Ứng viên " + application.getId(),
                contactVisible ? application.getCandidate().getEmail() : null,
                application.getStatus(), application.getMatchScore(),
                MatchView.of(match == null ? null : match.explanation()), match == null ? List.of() : match.warnings(),
                VietnamTime.format(application.getCreatedAt()),
                application.getCvText(), application.getJob().getId(), application.getJob().getTitle());
    }

    private RankedCandidatesResponse.Item snapshot(JobApplication application) {
        if (application.getMatchSnapshot() == null) {
            return null;
        }

        try {
            return mapper.readValue(application.getMatchSnapshot(), RankedCandidatesResponse.Item.class);
        } catch (JsonProcessingException exception) {
            log.warn("Không đọc được kết quả đối chiếu của hồ sơ {}", application.getId());
            return null;
        }
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private JobApplication ownedApplication(Long userId, Long applicationId) {
        JobApplication application = application(applicationId);

        if (!application.getJob().isOwnedBy(userId)) {
            throw new AccessDeniedException("Hồ sơ thuộc công ty khác");
        }

        if (application.getStatus() == ApplicationStatus.WITHDRAWN) {
            throw new NotFoundException("Ứng viên đã rút hồ sơ này");
        }

        return application;
    }

    private JobApplication application(Long id) {
        return applications.findById(id).orElseThrow(() -> new NotFoundException("Hồ sơ không tồn tại"));
    }
}
