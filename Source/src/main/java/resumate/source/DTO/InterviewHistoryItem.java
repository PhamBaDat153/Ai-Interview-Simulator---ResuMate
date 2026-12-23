package resumate.source.DTO;

import resumate.source.Ultilities.VietnamTime;

import java.time.Instant;

/**
 * Một dòng trong danh sách lịch sử phỏng vấn (không tải snapshot).
 */
public interface InterviewHistoryItem {

    String getId();

    String getPosition();

    String getDetail();

    Integer getScore();

    Instant getCreatedAt();

    default String getCreatedText() {
        return VietnamTime.format(getCreatedAt());
    }
}
