package resumate.source.Model;

import lombok.Getter;

/**
 * Những cài đặt quản trị viên đổi được trên web. Chưa đổi thì dùng giá trị trong cấu hình.
 */
@Getter
public enum SettingKey {
    AI_ACCOUNT_LIMIT("Lượt AI mỗi tài khoản"),
    AI_GUEST_LIMIT("Lượt AI mỗi khách"),
    VOICE_ENABLED("Phỏng vấn bằng giọng nói"),
    COACHING_ENABLED("Luyện tập có hướng dẫn"),
    SITE_NOTICE("Thông báo trên trang"),
    MONTHLY_BUDGET("Ngân sách tháng"),
    INPUT_PRICE("Đơn giá token gửi đi"),
    OUTPUT_PRICE("Đơn giá token nhận về"),
    VOICE_MINUTE_PRICE("Đơn giá phút giọng nói"),
    ERROR_ALERT_PERCENT("Ngưỡng cảnh báo lỗi AI");

    private final String label;

    SettingKey(String label) {
        this.label = label;
    }
}
