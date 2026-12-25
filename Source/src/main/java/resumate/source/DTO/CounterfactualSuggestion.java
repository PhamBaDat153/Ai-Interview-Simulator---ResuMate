package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Ethical counterfactual: "if you learn/gain X, score may move A → B".
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class CounterfactualSuggestion {

    private List<String> add;

    @JsonProperty("hypothetical_text")
    private String hypotheticalText;

    @JsonProperty("score_before")
    private Double scoreBefore;

    @JsonProperty("score_after")
    private Double scoreAfter;

    private Double threshold;

    @JsonProperty("crosses_threshold")
    private Boolean crossesThreshold;
}
