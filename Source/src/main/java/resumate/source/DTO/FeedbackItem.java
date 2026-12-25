package resumate.source.DTO;

import resumate.source.Model.Feedback;
import resumate.source.Ultilities.VietnamTime;

public record FeedbackItem(Long id, String createdText, String feature, boolean helpful, String message,
                           boolean handled, String adminNote) {

    public static FeedbackItem of(Feedback feedback) {
        return new FeedbackItem(feedback.getId(), VietnamTime.format(feedback.getCreatedAt()),
                feedback.getFeature().getLabel(), feedback.isHelpful(), feedback.getMessage(),
                feedback.getHandledAt() != null, feedback.getAdminNote());
    }
}
