package resumate.source.Model;

import lombok.Getter;

/**
 * Trạng thái gửi một thay đổi sang chỉ mục tìm kiếm.
 */
@Getter
public enum OutboxStatus {
    PENDING("Chờ gửi"),
    DONE("Đã gửi"),
    DEAD("Gửi thất bại");

    // Nhãn tiếng Việt hiển thị trên giao diện.
    private final String label;

    OutboxStatus(String label) {
        this.label = label;
    }
}
