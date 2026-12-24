package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * Nested XAI payload on a job hit or explain endpoint.
 * Every field is nullable so missing v1 responses never break UI.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ExplanationView {

    private List<RequirementCoverage> coverage;

    private List<RequirementCoverage> gaps;

    private List<CounterfactualSuggestion> counterfactuals;

    private LevelFit level;

    @JsonProperty("token_attribution")
    private Object tokenAttribution;

    private Map<String, String> method;

    /**
     * So cấp bậc: điểm được nhân với factor, bằng 1 khi hai bên gần nhau. cv và job là tên cấp bậc (JUNIOR, SENIOR...).
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LevelFit(String cv, String job, Double years, Double factor) {
    }
}
