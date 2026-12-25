package resumate.source.Service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import resumate.source.DTO.JobDetail;
import resumate.source.DTO.JobCard;
import resumate.source.DTO.JobForm;
import resumate.source.DTO.RecruiterJobItem;
import resumate.source.DTO.SecurityScanResult;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.Company;
import resumate.source.Model.CompanyStatus;
import resumate.source.Model.JobPosting;
import resumate.source.Model.JobRequirement;
import resumate.source.Model.JobStatus;
import resumate.source.Model.NotFoundException;
import resumate.source.Model.RequirementKind;
import resumate.source.Repository.CompanyRepository;
import resumate.source.Repository.JobApplicationRepository;
import resumate.source.Repository.JobPostingRepository;
import resumate.source.Service.ml.MlClient;
import resumate.source.Ultilities.VietnamTime;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static resumate.source.Service.AccountService.require;

/**
 * Nhà tuyển dụng soạn, đăng và đóng tin. Mọi thao tác kiểm tra tin có thuộc công ty của người dùng hay không.
 */
@Service
public class RecruiterJobService {

    public static final int MAX_DAYS = 90;
    static final int MAX_REQUIREMENTS = 30;
    static final int MAX_DESCRIPTION_CHARS = 20_000;
    private static final int MAX_SUGGESTION_CHARS = 60_000;

    private final JobPostingRepository jobs;
    private final CompanyRepository companies;
    private final JobApplicationRepository applications;
    private final JobIndexService indexService;
    private final MlClient mlClient;
    private final TransactionTemplate transaction;

    public RecruiterJobService(JobPostingRepository jobs,
                               CompanyRepository companies,
                               JobApplicationRepository applications,
                               JobIndexService indexService,
                               MlClient mlClient,
                               PlatformTransactionManager transactionManager) {
        this.jobs = jobs;
        this.companies = companies;
        this.applications = applications;
        this.indexService = indexService;
        this.mlClient = mlClient;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Transactional(readOnly = true)
    public List<RecruiterJobItem> list(Long userId) {
        List<JobPosting> own = jobs.findByCompanyIdOrderByUpdatedAtDesc(company(userId).getId());
        Map<Long, Long> applicants = own.isEmpty() ? Map.of()
                : applications.countByJob(own.stream().map(JobPosting::getId).toList()).stream()
                        .collect(Collectors.toMap(row -> (Long) row[0], row -> (Long) row[1]));

        return own.stream()
                .map(job -> new RecruiterJobItem(JobCard.of(job), job.getStatus(), job.isActive(Instant.now()),
                        job.getReviewNote(), applicants.getOrDefault(job.getId(), 0L)))
                .toList();
    }

    @Transactional(readOnly = true)
    public JobForm form(Long userId, Long jobId) {
        return JobForm.of(owned(userId, jobId));
    }

    @Transactional(readOnly = true)
    public JobDetail detail(Long userId, Long jobId) {
        return JobDetail.of(owned(userId, jobId));
    }

    /**
     * Lưu tin (jobId null = tin mới). Nội dung được quét trước khi lưu: thông tin liên lạc cá nhân bị ẩn,
     * tin có đoạn trông như chỉ dẫn cho AI bị đánh dấu để người duyệt xem.
     */
    public Long save(Long userId, Long jobId, JobForm form) {
        Content content = validate(form);
        // Gọi dịch vụ ML ngoài transaction để không giữ kết nối cơ sở dữ liệu trong lúc chờ.
        Scanned scanned = scan(content);

        return transaction.execute(status -> {
            JobPosting job;

            if (jobId == null) {
                Company company = company(userId);
                require(company.getStatus() == CompanyStatus.APPROVED,
                        "Công ty của bạn chưa được duyệt nên chưa tạo tin được");
                job = new JobPosting();
                job.setCompany(company);
                job.setCreatedAt(Instant.now());
            } else {
                job = owned(userId, jobId);
                applications.forgetMatches(jobId);
            }

            apply(job, form, scanned);

            // Tin đang hiện mà sửa thành nội dung đáng ngờ thì phải duyệt lại.
            if (job.getStatus() == JobStatus.PUBLISHED) {
                String reason = reviewReason(job);

                if (reason != null) {
                    job.moveTo(JobStatus.PENDING_REVIEW);
                    job.setReviewNote(reason);
                }
            }

            jobs.save(job);

            if (job.getPublishedAt() != null) {
                indexService.enqueue(job.getId());
            }

            return job.getId();
        });
    }

    /**
     * Đăng tin. Tin đầu tiên của công ty và tin có nội dung đáng ngờ phải chờ quản trị viên duyệt.
     */
    @Transactional
    public JobStatus publish(Long userId, Long jobId) {
        JobPosting job = owned(userId, jobId);
        requirePublishable(job);

        String reason = job.getStatus() == JobStatus.REJECTED
                ? "Tin từng bị từ chối nên cần được duyệt lại"
                : !jobs.existsByCompanyIdAndPublishedAtNotNull(job.getCompany().getId())
                        ? "Tin đầu tiên của công ty cần được quản trị viên duyệt"
                        : reviewReason(job);

        if (reason == null) {
            job.moveTo(JobStatus.PUBLISHED);
            job.setPublishedAt(Instant.now());
        } else {
            job.moveTo(JobStatus.PENDING_REVIEW);
        }

        job.setReviewNote(reason);
        job.touch();
        indexService.enqueue(jobId);
        return job.getStatus();
    }

    @Transactional
    public void close(Long userId, Long jobId) {
        JobPosting job = owned(userId, jobId);
        job.moveTo(JobStatus.CLOSED);
        job.touch();
        indexService.enqueue(jobId);
    }

    /**
     * Chỉ xóa được tin chưa từng đăng; tin đã đăng có thể đã có hồ sơ nên chỉ đóng lại.
     */
    @Transactional
    public void delete(Long userId, Long jobId) {
        JobPosting job = owned(userId, jobId);
        require(job.getPublishedAt() == null, "Tin đã từng đăng thì chỉ đóng lại, không xóa được");
        jobs.delete(job);
    }

    /**
     * Đóng các tin đã quá hạn. Trong lúc chờ lượt chạy tiếp theo, tin quá hạn vẫn bị ẩn vì mọi truy vấn đều so hạn.
     */
    @Transactional
    @Scheduled(initialDelayString = "${resumate.jobs.expiry-interval:PT15M}",
            fixedDelayString = "${resumate.jobs.expiry-interval:PT15M}")
    public void expireJobs() {
        for (Long id : jobs.findExpiredIds(Instant.now())) {
            JobPosting job = jobs.findById(id).orElseThrow();
            job.moveTo(JobStatus.EXPIRED);
            job.touch();
            indexService.enqueue(id);
        }
    }

    static void requirePublishable(JobPosting job) {
        Instant now = Instant.now();

        require(job.getCompany() == null || job.getCompany().getStatus() == CompanyStatus.APPROVED,
                "Công ty của bạn chưa được duyệt nên chưa đăng tin được");
        require(job.getRequirements().stream().anyMatch(item -> item.getKind() == RequirementKind.MUST),
                "Cần ít nhất một yêu cầu bắt buộc trước khi đăng tin");
        require(job.getExpiresAt() != null && job.getExpiresAt().isAfter(now), "Hạn nộp hồ sơ phải sau hôm nay");
        require(job.getExpiresAt().isBefore(now.plus(Duration.ofDays(MAX_DAYS + 1))),
                "Hạn nộp hồ sơ tối đa " + MAX_DAYS + " ngày kể từ hôm nay");
    }

    JobPosting owned(Long userId, Long jobId) {
        JobPosting job = jobs.findById(jobId).orElseThrow(() -> new NotFoundException("Tin tuyển dụng không tồn tại"));

        if (!job.isOwnedBy(userId)) {
            throw new AccessDeniedException("Tin tuyển dụng thuộc công ty khác");
        }

        return job;
    }

    private Company company(Long userId) {
        return companies.findByOwnerId(userId)
                .orElseThrow(() -> new IllegalArgumentException("Bạn cần khai báo công ty trước"));
    }

    private static String reviewReason(JobPosting job) {
        if (job.isInjectionFlagged()) {
            return "Nội dung có đoạn trông như chỉ dẫn dành cho AI, cần quản trị viên xem lại";
        }

        String text = String.join("\n", job.getTitle(),
                job.getRequirements().stream().map(JobRequirement::getText).collect(Collectors.joining("\n")),
                job.getDescription());
        List<String> fraud = JobContentPolicy.fraudPhrases(text);

        if (!fraud.isEmpty()) {
            return quoting("Có dấu hiệu thu tiền, giữ giấy tờ hoặc lừa đảo ứng viên", fraud);
        }

        List<String> phrases = JobContentPolicy.discriminatoryPhrases(text);
        return phrases.isEmpty() ? null : quoting("Có câu chữ có thể phân biệt đối xử", phrases);
    }

    private static String quoting(String problem, List<String> phrases) {
        String text = problem + ": \"" + String.join("\", \"", phrases) + "\"";
        return text.length() <= 500 ? text : text.substring(0, 497) + "...";
    }

    // ===================== Kiểm tra và quét nội dung =====================

    private record Content(String title, String location, List<JobRequirement> requirements, String description) {
    }

    private record Scanned(Content content, boolean injectionFlagged) {
    }

    private static Content validate(JobForm form) {
        String title = trim(form.getTitle());
        String location = trim(form.getLocation());
        String description = trim(form.getDescription()).replace("\r\n", "\n");

        require(!title.isEmpty() && title.length() <= 200, "Tên vị trí phải có từ 1 đến 200 ký tự");
        require(!location.isEmpty() && location.length() <= 120, "Địa điểm phải có từ 1 đến 120 ký tự");
        require(!description.isEmpty(), "Vui lòng nhập mô tả công việc");
        require(description.length() <= MAX_DESCRIPTION_CHARS, "Mô tả công việc tối đa 20.000 ký tự");
        require(form.getLevel() != null && form.getEmploymentType() != null && form.getWorkMode() != null
                && form.getLanguage() != null, "Vui lòng chọn đủ cấp độ, hình thức, nơi làm việc và ngôn ngữ");
        require(form.getSalaryMin() == null || form.getSalaryMin() >= 0 && form.getSalaryMin() <= 10_000,
                "Lương tối thiểu không hợp lệ");
        require(form.getSalaryMax() == null || form.getSalaryMax() >= 0 && form.getSalaryMax() <= 10_000,
                "Lương tối đa không hợp lệ");
        require(form.getSalaryMin() == null || form.getSalaryMax() == null || form.getSalaryMin() <= form.getSalaryMax(),
                "Lương tối thiểu không được lớn hơn lương tối đa");

        List<JobRequirement> requirements = new ArrayList<>();
        requirements.addAll(lines(form.getMustHave(), RequirementKind.MUST));
        requirements.addAll(lines(form.getNiceToHave(), RequirementKind.NICE));
        require(requirements.size() <= MAX_REQUIREMENTS, "Tối đa " + MAX_REQUIREMENTS + " yêu cầu cho một tin");
        return new Content(title, location, requirements, description);
    }

    private static List<JobRequirement> lines(String text, RequirementKind kind) {
        return trim(text).lines()
                // Bỏ gạch đầu dòng khi nhà tuyển dụng dán từ văn bản khác.
                .map(line -> line.strip().replaceFirst("^[-*•+]\\s*", ""))
                .filter(line -> !line.isBlank())
                .peek(line -> require(line.length() <= JobRequirement.MAX_LENGTH,
                        "Mỗi yêu cầu tối đa " + JobRequirement.MAX_LENGTH + " ký tự"))
                .map(line -> new JobRequirement(kind, line))
                .toList();
    }

    /**
     * Quét một lần cho cả tin: dòng đầu là tên vị trí, tiếp theo là từng yêu cầu, còn lại là mô tả.
     */
    private Scanned scan(Content content) {
        List<String> parts = new ArrayList<>();
        parts.add(content.title());
        content.requirements().forEach(item -> parts.add(item.getText()));
        parts.add(content.description());

        String text = String.join("\n", parts);
        SecurityScanResult result = mlClient.scan(text, "JD");
        String[] scrubbed = result.scrubbedText().split("\n", parts.size());

        if (scrubbed.length != parts.size()
                || result.scrubbedText().lines().count() != text.lines().count()) {
            throw new AiServiceException(MlClient.UNAVAILABLE);
        }

        List<JobRequirement> requirements = new ArrayList<>();

        for (int index = 0; index < content.requirements().size(); index++) {
            requirements.add(new JobRequirement(content.requirements().get(index).getKind(),
                    cut(scrubbed[index + 1], JobRequirement.MAX_LENGTH)));
        }

        return new Scanned(new Content(cut(scrubbed[0], 200), content.location(), requirements,
                scrubbed[scrubbed.length - 1]), result.injectionFlagged());
    }

    private static void apply(JobPosting job, JobForm form, Scanned scanned) {
        Content content = scanned.content();
        String suggestion = trim(form.getAiSuggestion());

        // Công ty đổi tên thì tin vẫn hiện tên cũ cho tới khi quản trị viên duyệt tên mới.
        if (job.getCompany().getStatus() == CompanyStatus.APPROVED) {
            job.setCompanyName(job.getCompany().getName());
        }

        job.setTitle(content.title());
        job.setLocation(content.location());
        job.setDescription(content.description());
        job.getRequirements().clear();
        job.getRequirements().addAll(content.requirements());
        job.setInjectionFlagged(scanned.injectionFlagged());
        job.setLevel(form.getLevel());
        job.setEmploymentType(form.getEmploymentType());
        job.setWorkMode(form.getWorkMode());
        job.setLanguage(form.getLanguage());
        job.setSalaryMin(dong(form.getSalaryMin()));
        job.setSalaryMax(dong(form.getSalaryMax()));
        // Hết hạn vào cuối ngày đã chọn, theo giờ Việt Nam.
        job.setExpiresAt(form.getExpiresOn() == null ? null
                : form.getExpiresOn().plusDays(1).atStartOfDay(VietnamTime.ZONE).toInstant());
        job.setAiSuggestion(suggestion.isEmpty() || suggestion.length() > MAX_SUGGESTION_CHARS ? null : suggestion);
        job.touch();
    }

    private static Long dong(Double millions) {
        return millions == null || millions == 0 ? null : Math.round(millions * 1_000_000);
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
