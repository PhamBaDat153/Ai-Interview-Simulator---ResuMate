package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Tin tuyển dụng gửi sang dịch vụ ML để lập chỉ mục.
 */
public record JobIndexDocument(
        @JsonProperty("job_id") String jobId,
        String title,
        String company,
        String location,
        String level,
        String language,
        @JsonProperty("salary_min") Long salaryMin,
        @JsonProperty("salary_max") Long salaryMax,
        String description,
        List<Requirement> requirements,
        String source,
        @JsonProperty("is_active") boolean active,
        @JsonProperty("expires_at") String expiresAt,
        @JsonProperty("updated_at") String updatedAt) {

    // kind: MUST hoặc NICE.
    public record Requirement(String kind, String text) {
    }
}
