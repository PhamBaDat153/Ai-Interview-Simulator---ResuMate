package resumate.source.DTO;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import resumate.source.Model.EmploymentType;
import resumate.source.Model.InterviewLanguage;
import resumate.source.Model.InterviewLevel;
import resumate.source.Model.JobPosting;
import resumate.source.Model.WorkMode;
import resumate.source.Ultilities.VietnamTime;

import java.time.LocalDate;

/**
 * Form soạn tin tuyển dụng. Mỗi dòng trong mustHave, niceToHave là một yêu cầu. Lương tính bằng triệu đồng.
 */
@Data
@NoArgsConstructor
public class JobForm {
    private String title;
    private InterviewLevel level;
    private EmploymentType employmentType;
    private WorkMode workMode;
    private String location;
    private Double salaryMin;
    private Double salaryMax;
    private InterviewLanguage language;
    private String description;
    private String mustHave;
    private String niceToHave;

    // Gợi ý gốc của AI, để so với yêu cầu nhà tuyển dụng chốt cuối cùng.
    private String aiSuggestion;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate expiresOn;

    public static JobForm withDefaults() {
        JobForm form = new JobForm();
        form.setLevel(InterviewLevel.JUNIOR);
        form.setEmploymentType(EmploymentType.FULL_TIME);
        form.setWorkMode(WorkMode.ONSITE);
        form.setLanguage(InterviewLanguage.VI);
        form.setExpiresOn(LocalDate.now(VietnamTime.ZONE).plusDays(30));
        return form;
    }

    public static JobForm of(JobPosting job) {
        JobDetail detail = JobDetail.of(job);
        JobForm form = new JobForm();
        form.setTitle(job.getTitle());
        form.setLevel(job.getLevel());
        form.setEmploymentType(job.getEmploymentType());
        form.setWorkMode(job.getWorkMode());
        form.setLocation(job.getLocation());
        form.setSalaryMin(job.getSalaryMin() == null ? null : job.getSalaryMin() / 1_000_000.0);
        form.setSalaryMax(job.getSalaryMax() == null ? null : job.getSalaryMax() / 1_000_000.0);
        form.setLanguage(job.getLanguage());
        form.setDescription(job.getDescription());
        form.setMustHave(String.join("\n", detail.must()));
        form.setNiceToHave(String.join("\n", detail.nice()));
        form.setAiSuggestion(job.getAiSuggestion());
        form.setExpiresOn(job.getExpiresAt() == null ? null
                : job.getExpiresAt().atZone(VietnamTime.ZONE).toLocalDate());
        return form;
    }
}
