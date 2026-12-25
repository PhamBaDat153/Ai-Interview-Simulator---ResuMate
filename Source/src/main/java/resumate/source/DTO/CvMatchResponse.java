package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Kết quả dịch vụ ML đối chiếu CV với mô tả công việc. Chỉ khai báo những phần trang web dùng tới.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CvMatchResponse(List<Candidate> candidates) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Candidate(Explanation explanation) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Explanation(List<Requirement> coverage) {
    }

    /**
     * kind: MUST hoặc NICE. coverage: xác suất CV đáp ứng, từ 0 đến 1. years: null nếu yêu cầu không nói số năm.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Requirement(String kind, Text requirement, Double coverage, Years years) {

        // Từ mức này trở lên coi là CV có bằng chứng cho yêu cầu.
        private static final double COVERED = 0.6;

        public boolean must() {
            return !"NICE".equals(kind);
        }

        public double score() {
            return coverage == null ? 0 : coverage;
        }

        public boolean covered() {
            // coverage đã bị giảm theo số năm; chia lại để xét riêng kỹ năng, rồi mới xét số năm.
            return score() / (years == null ? 1 : years.factor()) >= COVERED && (years == null || years.enough());
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Text(String text) {
    }

    /**
     * wanted: số năm được yêu cầu. shown: số năm đọc được từ CV, null nếu CV không cho biết.
     * factor: phần còn lại của coverage sau khi tính số năm.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Years(int wanted, Double shown, double factor) {

        boolean enough() {
            return shown == null || Math.round(shown) >= wanted;
        }
    }
}
