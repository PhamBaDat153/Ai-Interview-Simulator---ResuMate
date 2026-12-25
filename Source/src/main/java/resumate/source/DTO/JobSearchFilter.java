package resumate.source.DTO;

import resumate.source.Model.InterviewLevel;

/**
 * Bộ lọc có cấu trúc khi tìm việc. salaryMin là đồng mỗi tháng.
 */
public record JobSearchFilter(String location, InterviewLevel level, Long salaryMin) {

    public JobSearchFilter {
        location = location == null || location.isBlank() ? null : location.trim();
        salaryMin = salaryMin == null || salaryMin <= 0 ? null : salaryMin;
    }

    public static JobSearchFilter none() {
        return new JobSearchFilter(null, null, null);
    }
}
