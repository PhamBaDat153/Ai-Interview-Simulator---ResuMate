package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class JobHitView {

    @JsonProperty("job_id")
    private String jobId;

    private String title;
    private String company;
    private String location;
    private String language;

    @JsonProperty("is_active")
    private boolean active;

    /** v1 overall score (kept for stub / BM25 path). */
    private double score;

    private List<String> reasons;
    private String description;
    private String requirements;
    private String url;
    private String source;

    /** Optional v2 score breakdown; null when provider does not send it. */
    private ScoreBreakdown scores;

    /** Optional v2 explanation; null → UI shows v1 card only. */
    private ExplanationView explanation;
}
