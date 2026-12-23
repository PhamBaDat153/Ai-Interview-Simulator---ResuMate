package resumate.source.Model;

/**
 * Dịch vụ AI (Gemini) lỗi tạm thời: mất kết nối, quá tải, phản hồi không hợp lệ... Có thể thử lại.
 */
public class AiServiceException extends IllegalStateException {
    public AiServiceException(String message) {
        super(message);
    }

    public AiServiceException(String message, Throwable cause) {
        super(message, cause);
    }
}
