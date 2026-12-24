package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Tình trạng chỉ mục của dịch vụ ML. checksum tính từ mã tin và thời điểm sửa nên phát hiện được tin bị lệch.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record MlIndexStats(
        @JsonProperty("count_total") int total,
        @JsonProperty("count_active") int active,
        String checksum,
        @JsonProperty("index_version") String indexVersion,
        @JsonProperty("pipeline_version") String pipelineVersion) {
}
