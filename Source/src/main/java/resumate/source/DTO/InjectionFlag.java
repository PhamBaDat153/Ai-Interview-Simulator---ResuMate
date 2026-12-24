package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Một đoạn trông như chỉ dẫn dành cho AI trong CV hoặc JD.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InjectionFlag(String rule, String severity, Integer start, Integer end, String text) {
}
