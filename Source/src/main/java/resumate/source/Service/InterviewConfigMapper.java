package resumate.source.Service;

import org.springframework.stereotype.Component;
import resumate.source.DTO.CreateInterviewSessionRequest;
import resumate.source.Model.InterviewConfig;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewStyle;

import java.util.regex.Pattern;

/**
 * Kiểm tra cấu hình người dùng nhập và chuyển thành InterviewConfig.
 */
@Component
public class InterviewConfigMapper {

    public static final int MIN_QUESTIONS = 3;
    public static final int MAX_QUESTIONS = 10;
    // Người dùng không chọn thời lượng: buổi phỏng vấn dài theo số câu hỏi.
    public static final int MINUTES_PER_QUESTION = 2;
    public static final int MAX_FOLLOW_UPS = 2;
    // Luyện tập: mỗi câu được trả lời lại nhiều lần nên cần nhiều thời gian hơn và ít câu hơn.
    public static final int COACHING_MAX_QUESTIONS = 5;
    public static final int COACHING_DEFAULT_QUESTIONS = 3;
    public static final int COACHING_MINUTES_PER_QUESTION = 5;
    public static final int MAX_POSITION_LENGTH = 120;

    // Tên giọng đọc của Live API chỉ gồm chữ cái (ví dụ: Kore, Puck).
    private static final Pattern VOICE_NAME = Pattern.compile("[A-Za-z]{2,30}");

    public InterviewConfig toConfig(CreateInterviewSessionRequest form) {

        if (form == null) {
            throw new IllegalArgumentException(
                    "Yêu cầu thiết lập phỏng vấn không được để trống");
        }

        String position = trimToNull(form.getTargetPosition());

        if (position != null && position.length() > MAX_POSITION_LENGTH) {
            throw new IllegalArgumentException(
                    "Vị trí ứng tuyển tối đa " + MAX_POSITION_LENGTH + " ký tự");
        }

        require(form.getLevel(), "Vui lòng chọn cấp độ ứng viên");
        require(form.getInterviewType(), "Vui lòng chọn loại phỏng vấn");
        require(form.getDifficulty(), "Vui lòng chọn độ khó");
        require(form.getLanguage(), "Vui lòng chọn ngôn ngữ phỏng vấn");
        require(form.getPersona(), "Vui lòng chọn phong cách người phỏng vấn");
        require(form.getFeedbackTiming(), "Vui lòng chọn thời điểm nhận xét");

        InterviewStyle style = form.getStyle() == null ? InterviewStyle.SIMULATION : form.getStyle();
        boolean coaching = style == InterviewStyle.COACHING;
        int maxQuestions = coaching ? COACHING_MAX_QUESTIONS : MAX_QUESTIONS;
        Integer questionCount = form.getQuestionCount();

        if (questionCount == null
                || questionCount < MIN_QUESTIONS
                || questionCount > maxQuestions) {
            throw new IllegalArgumentException(
                    "Số câu hỏi phải từ " + MIN_QUESTIONS + " đến " + maxQuestions);
        }

        Integer maxFollowUps = form.getMaxFollowUps();

        if (maxFollowUps == null || maxFollowUps < 0 || maxFollowUps > MAX_FOLLOW_UPS) {
            throw new IllegalArgumentException(
                    "Số câu hỏi đào sâu tối đa phải từ 0 đến " + MAX_FOLLOW_UPS);
        }

        InterviewMode mode = form.getMode() == null ? InterviewMode.VOICE : form.getMode();
        // Giọng đọc chỉ có ý nghĩa ở chế độ giọng nói.
        String voiceName = mode == InterviewMode.VOICE ? trimToNull(form.getVoiceName()) : null;

        if (voiceName != null && !VOICE_NAME.matcher(voiceName).matches()) {
            throw new IllegalArgumentException("Giọng đọc không hợp lệ");
        }

        return InterviewConfig.builder()
                .targetPosition(position)
                .level(form.getLevel())
                .interviewType(form.getInterviewType())
                .difficulty(form.getDifficulty())
                .questionCount(questionCount)
                .durationMinutes(questionCount * (coaching ? COACHING_MINUTES_PER_QUESTION : MINUTES_PER_QUESTION))
                .language(form.getLanguage())
                .persona(form.getPersona())
                .maxFollowUps(maxFollowUps)
                .feedbackTiming(form.getFeedbackTiming())
                .mode(mode)
                .style(style)
                .voiceName(voiceName)
                .build();
    }

    private void require(Object value, String message) {
        if (value == null) {
            throw new IllegalArgumentException(message);
        }
    }

    private String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }

        return value.trim();
    }
}
