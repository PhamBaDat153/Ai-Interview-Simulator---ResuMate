package resumate.source.Model;

import lombok.Getter;

/**
 * Yêu cầu bắt buộc hay ưu tiên.
 */
@Getter
public enum RequirementKind {
    MUST("Bắt buộc"),
    NICE("Ưu tiên");

    // Nhãn tiếng Việt hiển thị trên giao diện.
    private final String label;

    RequirementKind(String label) {
        this.label = label;
    }
}
