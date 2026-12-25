package resumate.source.Model;

import lombok.Getter;

/**
 * Kết quả của một lần gọi AI.
 */
@Getter
public enum AiOutcome {
    SUCCESS("Thành công"),
    RATE_LIMITED("Vượt hạn mức của nhà cung cấp"),
    UNREACHABLE("Không kết nối được hoặc chờ quá lâu"),
    SERVICE_ERROR("Dịch vụ AI báo lỗi"),
    BAD_RESPONSE("Trả lời sai định dạng");

    private final String label;

    AiOutcome(String label) {
        this.label = label;
    }
}
