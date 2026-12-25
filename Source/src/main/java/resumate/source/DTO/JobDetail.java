package resumate.source.DTO;

import resumate.source.Model.CompanyStatus;
import resumate.source.Model.InterviewLanguage;
import resumate.source.Model.InterviewLevel;
import resumate.source.Model.JobPosting;
import resumate.source.Model.JobRequirement;
import resumate.source.Model.JobStatus;
import resumate.source.Model.RequirementKind;

import java.time.Instant;
import java.util.List;

/**
 * Trang chi tiết của một tin tuyển dụng.
 * version là bản đang xem, để quản trị viên không duyệt nhầm bản vừa bị sửa.
 */
public record JobDetail(JobCard card, String companyWebsite, InterviewLevel level, InterviewLanguage language,
                        String description, List<String> must, List<String> nice, JobStatus status, boolean active,
                        String reviewNote, boolean injectionFlagged, long version) {

    public static JobDetail of(JobPosting job) {
        return new JobDetail(JobCard.of(job),
                job.getCompany() == null || job.getCompany().getStatus() != CompanyStatus.APPROVED
                        ? null : job.getCompany().getWebsite(),
                job.getLevel(), job.getLanguage(), job.getDescription(),
                texts(job, RequirementKind.MUST), texts(job, RequirementKind.NICE),
                job.getStatus(), job.isActive(Instant.now()), job.getReviewNote(), job.isInjectionFlagged(),
                job.getUpdatedAt().toEpochMilli());
    }

    /**
     * Toàn bộ tin dưới dạng chữ, để đánh giá CV hoặc phỏng vấn thử theo đúng tin này.
     */
    public String asText() {
        boolean english = language == InterviewLanguage.EN;
        StringBuilder text = new StringBuilder(card.title()).append('\n')
                .append(english ? "Company: " : "Công ty: ").append(card.companyName()).append('\n')
                .append(english ? "Location: " : "Địa điểm: ").append(card.location()).append("\n\n");

        append(text, english ? "Must have:" : "Yêu cầu bắt buộc:", must);
        append(text, english ? "Nice to have:" : "Ưu tiên:", nice);
        return text.append(english ? "Description:" : "Mô tả công việc:").append('\n').append(description).toString();
    }

    private static void append(StringBuilder text, String title, List<String> items) {
        if (!items.isEmpty()) {
            text.append(title).append('\n');
            items.forEach(item -> text.append("- ").append(item).append('\n'));
            text.append('\n');
        }
    }

    private static List<String> texts(JobPosting job, RequirementKind kind) {
        return job.getRequirements().stream()
                .filter(requirement -> requirement.getKind() == kind)
                .map(JobRequirement::getText)
                .toList();
    }
}
