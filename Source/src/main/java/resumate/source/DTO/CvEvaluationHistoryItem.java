package resumate.source.DTO;

import resumate.source.Ultilities.VietnamTime;

import java.time.Instant;

/**
 * Một dòng trong danh sách lịch sử đánh giá CV (không tải kết quả chi tiết).
 */
public interface CvEvaluationHistoryItem {

    String getId();

    String getTitle();

    String getDetail();

    Integer getScore();

    Instant getCreatedAt();

    default String getCreatedText() {
        return VietnamTime.format(getCreatedAt());
    }
}
