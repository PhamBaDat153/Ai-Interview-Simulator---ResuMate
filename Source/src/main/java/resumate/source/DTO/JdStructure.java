package resumate.source.DTO;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import resumate.source.Model.InterviewLevel;
import resumate.source.Model.RequirementKind;

import java.util.List;

/**
 * Mô tả công việc đã được AI tách thành yêu cầu riêng, kèm cảnh báo về câu chữ.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record JdStructure(String title, InterviewLevel level, List<Requirement> requirements, List<Warning> warnings) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Requirement(RequirementKind kind, String text) {
    }

    // quote: câu gốc trong mô tả công việc.
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Warning(WarningType type, String message, String quote) {
    }

    public enum WarningType {
        VAGUE, DISCRIMINATORY, CONTRADICTORY
    }
}
