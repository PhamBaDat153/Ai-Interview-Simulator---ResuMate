package resumate.source.Service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.DTO.CompanyView;
import resumate.source.DTO.JobDetail;
import resumate.source.Model.Company;
import resumate.source.Model.CompanyStatus;
import resumate.source.Model.JobPosting;
import resumate.source.Model.JobSource;
import resumate.source.Model.JobStatus;
import resumate.source.Model.NotFoundException;
import resumate.source.Model.RoleName;
import resumate.source.Repository.CompanyRepository;
import resumate.source.Repository.JobPostingRepository;
import resumate.source.Repository.RoleRepository;

import java.time.Instant;

import static resumate.source.Service.AccountService.require;

/**
 * Quản trị viên duyệt công ty và tin tuyển dụng.
 */
@Service
public class ModerationService {

    private static final int PAGE_SIZE = 20;
    private static final int MAX_NOTE_LENGTH = 500;

    private final CompanyRepository companies;
    private final JobPostingRepository jobs;
    private final RoleRepository roles;
    private final JobIndexService indexService;

    public ModerationService(CompanyRepository companies, JobPostingRepository jobs,
                             RoleRepository roles, JobIndexService indexService) {
        this.companies = companies;
        this.jobs = jobs;
        this.roles = roles;
        this.indexService = indexService;
    }

    public long pendingCompanies() {
        return companies.countByStatus(CompanyStatus.PENDING);
    }

    public long pendingJobs() {
        return jobs.countByStatusAndSource(JobStatus.PENDING_REVIEW, JobSource.PLATFORM);
    }

    @Transactional(readOnly = true)
    public Page<CompanyView> companies(CompanyStatus status, int page) {
        return companies.findByStatusOrderByUpdatedAtAsc(status, PageRequest.of(Math.max(page, 0), PAGE_SIZE))
                .map(CompanyView::of);
    }

    @Transactional(readOnly = true)
    public Page<JobDetail> jobs(JobStatus status, int page) {
        return jobs.findByStatusAndSourceOrderByUpdatedAtAsc(status, JobSource.PLATFORM,
                        PageRequest.of(Math.max(page, 0), PAGE_SIZE))
                .map(JobDetail::of);
    }

    @Transactional
    public String approveCompany(Long id, long version) {
        Company company = company(id);
        requireSeen(version, company.getUpdatedAt());
        company.setStatus(CompanyStatus.APPROVED);
        company.setReviewNote(null);
        company.setUpdatedAt(Instant.now());
        // Trang nhà tuyển dụng kiểm tra trạng thái công ty nên chủ công ty không cần đăng nhập lại.
        company.getOwner().getRoles().add(roles.findByName(RoleName.RECRUITER).orElseThrow());

        for (JobPosting job : jobs.findByCompanyIdOrderByUpdatedAtDesc(id)) {
            if (!company.getName().equals(job.getCompanyName())) {
                job.setCompanyName(company.getName());
                job.touch();
                indexService.enqueue(job.getId());
            }
        }

        return company.getName();
    }

    /**
     * Từ chối cũng dùng để thu hồi công ty đã duyệt: mọi tin đang hiện của công ty bị gỡ.
     */
    @Transactional
    public String rejectCompany(Long id, String reason) {
        Company company = company(id);
        String note = note(reason);
        company.setStatus(CompanyStatus.REJECTED);
        company.setReviewNote(note);
        company.setUpdatedAt(Instant.now());
        company.getOwner().getRoles().removeIf(role -> role.getName() == RoleName.RECRUITER);

        for (JobPosting job : jobs.findByCompanyIdOrderByUpdatedAtDesc(id)) {
            if (job.getStatus() == JobStatus.PUBLISHED || job.getStatus() == JobStatus.PENDING_REVIEW) {
                takeDown(job, "Công ty không còn được duyệt");
            }
        }

        return company.getName();
    }

    @Transactional
    public String approveJob(Long id, long version) {
        JobPosting job = job(id);
        requireSeen(version, job.getUpdatedAt());
        RecruiterJobService.requirePublishable(job);
        job.moveTo(JobStatus.PUBLISHED);
        job.setPublishedAt(Instant.now());
        job.setReviewNote(null);
        job.touch();
        indexService.enqueue(id);
        return job.getTitle();
    }

    @Transactional
    public String rejectJob(Long id, String reason) {
        JobPosting job = job(id);
        takeDown(job, note(reason));
        return job.getTitle();
    }

    private void takeDown(JobPosting job, String note) {
        job.moveTo(JobStatus.REJECTED);
        job.setReviewNote(note);
        job.touch();
        indexService.enqueue(job.getId());
    }

    /**
     * Nội dung có thể vừa bị sửa sau khi quản trị viên mở trang, nên chỉ duyệt đúng bản họ đang xem.
     */
    private static void requireSeen(long version, Instant updatedAt) {
        require(version == updatedAt.toEpochMilli(), "Nội dung vừa được sửa. Vui lòng xem lại rồi duyệt.");
    }

    private static String note(String reason) {
        String note = reason == null ? "" : reason.trim();
        require(!note.isEmpty(), "Vui lòng ghi lý do để nhà tuyển dụng biết cần sửa gì");
        require(note.length() <= MAX_NOTE_LENGTH, "Lý do tối đa " + MAX_NOTE_LENGTH + " ký tự");
        return note;
    }

    private Company company(Long id) {
        return companies.findById(id).orElseThrow(() -> new NotFoundException("Công ty không tồn tại"));
    }

    private JobPosting job(Long id) {
        return jobs.findById(id).orElseThrow(() -> new NotFoundException("Tin tuyển dụng không tồn tại"));
    }
}
