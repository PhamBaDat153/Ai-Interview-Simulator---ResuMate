package resumate.source.DTO;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import resumate.source.Model.InterviewDifficulty;
import resumate.source.Model.InterviewLanguage;
import resumate.source.Model.InterviewLevel;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewPersona;
import resumate.source.Model.InterviewStyle;
import resumate.source.Model.InterviewType;
import resumate.source.Model.PracticeSettings;

/**
 * Form thiết lập luyện tập mặc định trong trang tài khoản.
 */
@NoArgsConstructor
@AllArgsConstructor
@Data
public class PracticeSettingsForm {
    private InterviewStyle style;
    private InterviewMode mode;
    private InterviewLevel level;
    private InterviewType interviewType;
    private InterviewDifficulty difficulty;
    private InterviewLanguage language;
    private InterviewPersona persona;
    private String voiceName;

    public static PracticeSettingsForm withDefaults() {
        CreateInterviewSessionRequest form = CreateInterviewSessionRequest.withDefaults();
        return new PracticeSettingsForm(form.getStyle(), form.getMode(), form.getLevel(), form.getInterviewType(),
                form.getDifficulty(), form.getLanguage(), form.getPersona(), form.getVoiceName());
    }

    public static PracticeSettingsForm from(PracticeSettings settings) {
        return new PracticeSettingsForm(settings.getStyle(), settings.getMode(), settings.getLevel(),
                settings.getInterviewType(), settings.getDifficulty(), settings.getLanguage(),
                settings.getPersona(), settings.getVoiceName());
    }
}
