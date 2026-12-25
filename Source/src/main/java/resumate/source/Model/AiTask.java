package resumate.source.Model;

import lombok.Getter;

/**
 * Việc mà một lần gọi AI phục vụ, dùng cho số liệu quản trị.
 */
@Getter
public enum AiTask {
    CV_EVALUATION("Đánh giá CV"),
    INTERVIEW_PLAN("Soạn câu hỏi"),
    INTERVIEW_TURN("Phỏng vấn nhắn tin"),
    COACHING_TURN("Luyện tập nhắn tin"),
    INTERVIEW_REPORT("Báo cáo phỏng vấn"),
    COACHING_NOTEBOOK("Sổ tay luyện tập"),
    VOICE_TOKEN("Mở phiên giọng nói"),
    OTHER("Việc khác");

    private final String label;

    AiTask(String label) {
        this.label = label;
    }

    /**
     * Mỗi việc có một kiểu kết quả riêng.
     */
    public static AiTask of(Class<?> resultType) {
        return switch (resultType.getSimpleName()) {
            case "EvaluationResponse" -> CV_EVALUATION;
            case "InterviewPlan" -> INTERVIEW_PLAN;
            case "TextTurnResult" -> INTERVIEW_TURN;
            case "CoachTurnResult" -> COACHING_TURN;
            case "InterviewReport" -> INTERVIEW_REPORT;
            case "CoachingNotebook" -> COACHING_NOTEBOOK;
            default -> OTHER;
        };
    }
}
