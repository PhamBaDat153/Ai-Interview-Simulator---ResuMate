package resumate.source.Model;

import lombok.Getter;

/**
 * Nguồn của tin tuyển dụng. Dự án chỉ dùng tin đăng trên nền tảng và dữ liệu mô phỏng, không thu thập từ web khác.
 */
@Getter
public enum JobSource {
    PLATFORM("Nhà tuyển dụng đăng"),
    SYNTHETIC_SEED("Dữ liệu mô phỏng");

    // Nhãn tiếng Việt hiển thị trên giao diện.
    private final String label;

    JobSource(String label) {
        this.label = label;
    }
}
