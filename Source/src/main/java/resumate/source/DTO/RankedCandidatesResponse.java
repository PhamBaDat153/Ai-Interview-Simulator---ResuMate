package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;

/**
 * Hồ sơ được xếp theo mức khớp với một tin tuyển dụng. Điểm từ 0 đến 1.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RankedCandidatesResponse(
        @JsonProperty("pipeline_version") String pipelineVersion,
        List<Item> candidates) {

    /**
     * injectionFlags: số câu nhắm vào AI đã bị bỏ khỏi CV trước khi đối chiếu.
     * copiedRequirements: số yêu cầu được chép nguyên văn từ tin vào CV; các câu chép đã bị bỏ trước khi đối chiếu.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(@JsonProperty("candidate_id") String candidateId, double score,
                       ScoreBreakdown scores, ExplanationView explanation,
                       @JsonProperty("injection_flags") Integer injectionFlags,
                       @JsonProperty("copied_requirements") Integer copiedRequirements) {

        /**
         * Những điều nhà tuyển dụng nên biết trước khi tin vào điểm. Không tự loại hồ sơ nào.
         */
        public List<String> warnings() {
            List<String> warnings = new ArrayList<>();

            if (injectionFlags != null && injectionFlags > 0) {
                warnings.add("CV có " + injectionFlags + " câu nhắm vào hệ thống chấm điểm. Các câu này đã bị bỏ khi đối chiếu.");
            }

            if (copiedRequirements != null && copiedRequirements > 0) {
                warnings.add(copiedRequirements + " yêu cầu của tin nằm nguyên văn trong CV mà không có chi tiết nào, nên không được tính là bằng chứng.");
            }

            return warnings;
        }
    }
}
