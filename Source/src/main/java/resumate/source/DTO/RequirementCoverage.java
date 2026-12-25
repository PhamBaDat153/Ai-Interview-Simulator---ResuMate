package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Per-requirement coverage row for Job Match XAI (L1).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class RequirementCoverage {

    // MUST hoặc NICE.
    private String kind;
    private TextSpanView requirement;

    @JsonProperty("best_cv_span")
    private TextSpanView bestCvSpan;

    // Câu trong CV có nhắc bestCvSpan, khi bestCvSpan chỉ là một mục trong danh sách kỹ năng.
    private TextSpanView sentence;

    private Double coverage;

    private Double contribution;

    // Yêu cầu gộp nhiều kỹ năng ("Java, Spring Boot"): các kỹ năng chưa thấy trong CV.
    private List<String> missing;

    // Chỉ có khi yêu cầu nói số năm kinh nghiệm.
    private Years years;

    /**
     * wanted: số năm tin yêu cầu. shown: số năm đọc được từ CV, null nếu CV không cho biết.
     * factor: phần còn lại của coverage sau khi tính số năm.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Years(int wanted, Double shown, double factor) {

        public boolean enough() {
            return shown == null || Math.round(shown) >= wanted;
        }
    }
}
