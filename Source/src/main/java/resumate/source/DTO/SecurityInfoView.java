package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Việc dịch vụ ML đã làm với CV trước khi xử lý.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class SecurityInfoView {
    @JsonProperty("pii_scrubbed")
    private Boolean piiScrubbed;
    @JsonProperty("injection_flags")
    private List<InjectionFlag> injectionFlags;
}
