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
public class JobRecommendResponse {

    private String provider;
    private int count;
    private List<JobHitView> jobs;

    /** Optional v2 fields — null-safe for stub / v1 responses. */
    @JsonProperty("pipeline_version")
    private String pipelineVersion;

    private SecurityInfoView security;

    @JsonProperty("timing_ms")
    private TimingMsView timingMs;
}
