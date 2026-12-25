package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/**
 * Kết quả quét an toàn. counts chỉ có số lượng theo loại (EMAIL, PHONE...), không có giá trị gốc.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SecurityScanResult(
        @JsonProperty("scrubbed_text") String scrubbedText,
        @JsonProperty("pii_scrubbed") boolean piiScrubbed,
        Map<String, Integer> counts,
        @JsonProperty("injection_flagged") boolean injectionFlagged,
        @JsonProperty("injection_flags") List<InjectionFlag> injectionFlags) {
}
