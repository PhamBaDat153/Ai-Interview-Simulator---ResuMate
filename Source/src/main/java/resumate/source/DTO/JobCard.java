package resumate.source.DTO;

import resumate.source.Model.JobPosting;
import resumate.source.Ultilities.VietnamTime;

/**
 * Tin tuyển dụng trong danh sách.
 */
public record JobCard(Long id, String title, String companyName, String location, String levelLabel,
                      String workModeLabel, String employmentLabel, String salaryText, boolean synthetic,
                      String publishedText, String expiresText) {

    public static JobCard of(JobPosting job) {
        return new JobCard(job.getId(), job.getTitle(), job.getCompanyName(), job.getLocation(),
                job.getLevel().getLabel(), job.getWorkMode().getLabel(), job.getEmploymentType().getLabel(),
                salary(job.getSalaryMin(), job.getSalaryMax()), job.isSynthetic(),
                job.getPublishedAt() == null ? null : VietnamTime.format(job.getPublishedAt(), "dd/MM/yyyy"),
                job.getExpiresAt() == null ? null : VietnamTime.format(job.getExpiresAt(), "dd/MM/yyyy"));
    }

    static String salary(Long min, Long max) {
        if (min == null && max == null) {
            return "Lương thỏa thuận";
        }

        if (min != null && max != null) {
            return min.equals(max) ? millions(min) + " triệu" : millions(min) + " - " + millions(max) + " triệu";
        }

        return min != null ? "Từ " + millions(min) + " triệu" : "Đến " + millions(max) + " triệu";
    }

    private static String millions(long amount) {
        return amount % 1_000_000 == 0
                ? String.valueOf(amount / 1_000_000)
                : String.valueOf(Math.round(amount / 100_000.0) / 10.0).replace('.', ',');
    }
}
