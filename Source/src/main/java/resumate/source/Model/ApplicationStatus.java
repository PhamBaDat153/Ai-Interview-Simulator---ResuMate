package resumate.source.Model;

import lombok.Getter;

/**
 * Trạng thái hồ sơ ứng tuyển. Chỉ người thật đổi được trạng thái, hệ thống không tự loại hồ sơ.
 */
@Getter
public enum ApplicationStatus {
    SUBMITTED("Đã nộp"),
    SHORTLISTED("Vào vòng sau"),
    DECLINED("Chưa phù hợp"),
    WITHDRAWN("Đã rút");

    // Nhãn tiếng Việt hiển thị trên giao diện.
    private final String label;

    ApplicationStatus(String label) {
        this.label = label;
    }
}
