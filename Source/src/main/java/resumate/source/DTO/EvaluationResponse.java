package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Dữ liệu đánh giá của AI trả về cho người dùng khi họ điền CV + JD
 */
@AllArgsConstructor
@NoArgsConstructor
@Builder
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class EvaluationResponse {
    private int evaluationScore;
    private String summary;
    private List<String> strengths;
    private List<String> weaknesses;
    private List<String> improvements;

    // Trích dẫn làm bằng chứng cho từng ý; null với kết quả lưu trước khi có tính năng này.
    @JsonProperty("evidence_spans")
    private List<EvidenceSpan> evidenceSpans;
    private GroundingView grounding;

    /**
     * Các trích dẫn đã đối chiếu được của một ý, ví dụ ("strengths", 0).
     */
    public List<EvidenceSpan> evidenceFor(String field, int index) {
        String key = field + "[" + index + "]";

        return evidenceSpans == null ? List.of() : evidenceSpans.stream()
                .filter(span -> span != null && key.equals(span.getSupports())
                        && Boolean.TRUE.equals(span.getVerified()))
                .toList();
    }
}
