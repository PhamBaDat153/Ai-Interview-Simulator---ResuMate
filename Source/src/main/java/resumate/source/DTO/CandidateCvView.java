package resumate.source.DTO;

import resumate.source.Model.CandidateCv;
import resumate.source.Ultilities.VietnamTime;

/**
 * CV tìm việc của ứng viên, đúng như những gì hệ thống đang lưu.
 */
public record CandidateCvView(String text, String languageLabel, String hiddenSummary, boolean injectionFlagged,
                              boolean researchConsent, String updatedText) {

    public static CandidateCvView of(CandidateCv cv) {
        return new CandidateCvView(cv.getScrubbedText(), cv.getLanguage().getLabel(), cv.getHiddenSummary(),
                cv.isInjectionFlagged(), cv.getResearchConsentAt() != null, VietnamTime.format(cv.getUpdatedAt()));
    }
}
