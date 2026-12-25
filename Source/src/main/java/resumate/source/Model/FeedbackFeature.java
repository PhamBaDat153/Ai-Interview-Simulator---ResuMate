package resumate.source.Model;

import lombok.Getter;

/**
 * Những kết quả của AI mà người dùng đánh giá được.
 */
@Getter
public enum FeedbackFeature {
    CV_EVALUATION("Đánh giá CV"),
    INTERVIEW_REPORT("Báo cáo phỏng vấn"),
    COACHING_NOTEBOOK("Sổ tay luyện tập");

    private final String label;

    FeedbackFeature(String label) {
        this.label = label;
    }
}
