package resumate.source.DTO;

import resumate.source.Model.InterviewStyle;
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

    // null ở các buổi lưu trước khi có chế độ luyện tập.
    InterviewStyle getStyle();

    default boolean isCoaching() {
        return getStyle() == InterviewStyle.COACHING;
    }

    default String getCreatedText() {
        return VietnamTime.format(getCreatedAt());
    }
}
