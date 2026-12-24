package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Character-offset citation into scrubbed CV / JD / transcript (API v2).
 * All fields nullable for degrade-safe deserialization.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class EvidenceSpan {

    private String source;

    private Integer start;

    private Integer end;

    private String text;

    /** e.g. strengths[0] */
    private String supports;

    @JsonProperty("verified")
    private Boolean verified;
}
