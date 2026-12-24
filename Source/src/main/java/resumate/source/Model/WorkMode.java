package resumate.source.Model;

import lombok.Getter;

/**
 * Nơi làm việc.
 */
@Getter
public enum WorkMode {
    ONSITE("Tại văn phòng"),
    HYBRID("Linh hoạt"),
    REMOTE("Từ xa");

    // Nhãn tiếng Việt hiển thị trên giao diện.
    private final String label;

    WorkMode(String label) {
        this.label = label;
    }
}
