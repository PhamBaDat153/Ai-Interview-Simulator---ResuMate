package resumate.source.Service;

import resumate.source.Model.Company;
import resumate.source.Model.CompanyStatus;
import resumate.source.Model.EmploymentType;
import resumate.source.Model.InterviewLanguage;
import resumate.source.Model.InterviewLevel;
import resumate.source.Model.JobPosting;
import resumate.source.Model.JobRequirement;
import resumate.source.Model.JobSource;
import resumate.source.Model.JobStatus;
import resumate.source.Model.RequirementKind;
import resumate.source.Model.UserAccount;
import resumate.source.Model.WorkMode;

import java.time.Duration;
import java.time.Instant;

/**
 * Tin tuyển dụng đang mở, dùng trong test.
 */
public final class JobTestData {

    private JobTestData() {
    }

    public static JobPosting job(Long id, String title) {
        Instant now = Instant.now();
        JobPosting job = new JobPosting();
        job.setId(id);
        job.setTitle(title);
        job.setCompanyName("Công ty An");
        job.setLevel(InterviewLevel.JUNIOR);
        job.setEmploymentType(EmploymentType.FULL_TIME);
        job.setWorkMode(WorkMode.ONSITE);
        job.setLocation("Hà Nội");
        job.setDescription("Xây dựng và vận hành hệ thống.");
        job.setLanguage(InterviewLanguage.VI);
        job.setSource(JobSource.PLATFORM);
        job.setStatus(JobStatus.PUBLISHED);
        job.getRequirements().add(new JobRequirement(RequirementKind.MUST, "Java"));
        job.setPublishedAt(now);
        job.setExpiresAt(now.plus(Duration.ofDays(30)));
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        return job;
    }

    public static Company company(UserAccount owner, CompanyStatus status) {
        Company company = new Company();
        company.setOwner(owner);
        company.setName("Công ty An");
        company.setStatus(status);
        company.setCreatedAt(Instant.now());
        company.setUpdatedAt(Instant.now());
        return company;
    }
}
