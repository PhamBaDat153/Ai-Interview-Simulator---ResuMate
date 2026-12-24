package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Optional score parts from the retrieval / rerank pipeline.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ScoreBreakdown {

    @JsonProperty("final")
    private Double finalScore;

    private Double dense;

    private Double sparse;

    private Double coverage;

    @JsonProperty("cross_encoder")
    private Double crossEncoder;
}
