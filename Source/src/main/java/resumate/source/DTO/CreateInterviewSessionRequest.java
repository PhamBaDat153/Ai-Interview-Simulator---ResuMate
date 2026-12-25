package resumate.source.DTO;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.springframework.web.multipart.MultipartFile;
import resumate.source.Model.FeedbackTiming;
import resumate.source.Model.InterviewConfig;
import resumate.source.Model.InterviewDifficulty;
import resumate.source.Model.InterviewLanguage;
import resumate.source.Model.InterviewLevel;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewPersona;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewType;
import resumate.source.Service.InterviewConfigMapper;

/**
 * Dữ liệu người dùng gửi lên từ form thiết lập phỏng vấn trực tiếp.
 */
@AllArgsConstructor
@NoArgsConstructor
@Builder
@Data
public class CreateInterviewSessionRequest {
    @ToString.Exclude
    private String cvText;

    @ToString.Exclude
    private MultipartFile cvFile;

    // Dùng CV mặc định trong hồ sơ thay cho cvText, cvFile.
    private boolean useSavedCv;

    @ToString.Exclude
    private String jdText;

    @ToString.Exclude
    private MultipartFile jdFile;

    private String targetPosition;
    private InterviewLevel level;
    private InterviewType interviewType;
    private InterviewDifficulty difficulty;
    private Integer questionCount;
    private InterviewLanguage language;
    private InterviewPersona persona;
    private Integer maxFollowUps;
    private FeedbackTiming feedbackTiming;
    private InterviewMode mode;
    private String voiceName;

    /**
     * Form với các giá trị mặc định khi người dùng mở trang thiết lập lần đầu.
     */
    public static CreateInterviewSessionRequest withDefaults() {
        return CreateInterviewSessionRequest.builder()
                .level(InterviewLevel.JUNIOR)
                .interviewType(InterviewType.MIXED)
                .difficulty(InterviewDifficulty.MEDIUM)
                .questionCount(5)
                .language(InterviewLanguage.VI)
                .persona(InterviewPersona.FRIENDLY)
                .maxFollowUps(1)
                .feedbackTiming(FeedbackTiming.END_ONLY)
                .mode(InterviewMode.VOICE)
                .build();
    }

    /**
     * Form điền sẵn theo một tin tuyển dụng trên trang.
     */
    public static CreateInterviewSessionRequest forJob(JobDetail job) {
        String title = job.card().title();
        CreateInterviewSessionRequest form = withDefaults();
        form.setJdText(job.asText());
        form.setTargetPosition(title.length() <= InterviewConfigMapper.MAX_POSITION_LENGTH ? title : null);
        form.setLevel(job.level());
        form.setLanguage(job.language());
        return form;
    }

    /**
     * Form điền sẵn CV, JD và cấu hình của một buổi phỏng vấn trước ("Phỏng vấn lại với cấu hình này").
     */
    public static CreateInterviewSessionRequest fromSession(InterviewSession session) {
        InterviewConfig config = session.getConfig();

        return CreateInterviewSessionRequest.builder()
                .cvText(session.getCvText())
                .jdText(session.getJdText())
                .targetPosition(config.getTargetPosition())
                .level(config.getLevel())
                .interviewType(config.getInterviewType())
                .difficulty(config.getDifficulty())
                .questionCount(config.getQuestionCount())
                .language(config.getLanguage())
                .persona(config.getPersona())
                .maxFollowUps(config.getMaxFollowUps())
                .feedbackTiming(config.getFeedbackTiming())
                .mode(config.getMode())
                .voiceName(config.getVoiceName())
                .build();
    }
}
