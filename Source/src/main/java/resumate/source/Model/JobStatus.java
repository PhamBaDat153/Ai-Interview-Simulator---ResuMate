package resumate.source.Model;

import lombok.Getter;

/**
 * Vòng đời của tin tuyển dụng.
 */
@Getter
public enum JobStatus {
    DRAFT("Bản nháp"),
    PENDING_REVIEW("Chờ duyệt"),
    PUBLISHED("Đang tuyển"),
    REJECTED("Bị từ chối"),
    CLOSED("Đã đóng"),
    EXPIRED("Hết hạn");

    // Nhãn tiếng Việt hiển thị trên giao diện.
    private final String label;

    JobStatus(String label) {
        this.label = label;
    }

    /**
     * Chuyển trạng thái hợp lệ. Tin đã đóng hoặc hết hạn có thể đăng lại với hạn mới.
     */
    public boolean canBecome(JobStatus next) {
        return switch (this) {
            case DRAFT, REJECTED -> next == PENDING_REVIEW || next == PUBLISHED;
            case PENDING_REVIEW -> next == PUBLISHED || next == REJECTED || next == CLOSED;
            case PUBLISHED -> next == CLOSED || next == EXPIRED || next == REJECTED || next == PENDING_REVIEW;
            case CLOSED, EXPIRED -> next == PENDING_REVIEW || next == PUBLISHED;
        };
    }
}
