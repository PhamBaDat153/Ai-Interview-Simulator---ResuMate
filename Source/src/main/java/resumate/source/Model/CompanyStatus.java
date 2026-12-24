package resumate.source.Model;

import lombok.Getter;

/**
 * Trạng thái duyệt công ty. Chỉ công ty đã duyệt mới đăng được tin.
 */
@Getter
public enum CompanyStatus {
    PENDING("Chờ duyệt"),
    APPROVED("Đã duyệt"),
    REJECTED("Bị từ chối");

    // Nhãn tiếng Việt hiển thị trên giao diện.
    private final String label;

    CompanyStatus(String label) {
        this.label = label;
    }
}
