package resumate.source.Model;

import lombok.Getter;

/**
 * Loại hợp đồng.
 */
@Getter
public enum EmploymentType {
    FULL_TIME("Toàn thời gian"),
    PART_TIME("Bán thời gian"),
    INTERNSHIP("Thực tập"),
    CONTRACT("Theo hợp đồng");

    // Nhãn tiếng Việt hiển thị trên giao diện.
    private final String label;

    EmploymentType(String label) {
        this.label = label;
    }
}
