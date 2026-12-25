package resumate.source.Model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Cấu hình buổi phỏng vấn do người dùng chọn (đã được kiểm tra hợp lệ).
 */
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Data
public class InterviewConfig {
    // Vị trí ứng tuyển; null nghĩa là để AI tự suy ra từ JD.
    private String targetPosition;
    private InterviewLevel level;
    private InterviewType interviewType;
    private InterviewDifficulty difficulty;
    private int questionCount;
    private int durationMinutes;
    private InterviewLanguage language;
    private InterviewPersona persona;
    private int maxFollowUps;
    private FeedbackTiming feedbackTiming;
    private InterviewMode mode;
    private InterviewStyle style;

    // Giọng đọc của Live API, null = giọng mặc định.
    private String voiceName;

    // Các điểm người dùng đang luyện, lấy từ hồ sơ lúc tạo buổi. null ở các buổi cũ.
    private List<String> practicePoints;

    /**
     * Các buổi phỏng vấn lưu trước khi có chế độ nhắn tin không ghi hình thức: đều là giọng nói.
     */
    public InterviewMode getMode() {
        return mode == null ? InterviewMode.VOICE : mode;
    }

    /**
     * Các buổi lưu trước khi có chế độ luyện tập đều là phỏng vấn thử.
     */
    public InterviewStyle getStyle() {
        return style == null ? InterviewStyle.SIMULATION : style;
    }

    public List<String> getPracticePoints() {
        return practicePoints == null ? List.of() : practicePoints;
    }

    @JsonIgnore
    public boolean isCoaching() {
        return getStyle() == InterviewStyle.COACHING;
    }
}
