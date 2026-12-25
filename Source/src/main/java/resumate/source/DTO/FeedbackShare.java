package resumate.source.DTO;

/**
 * Tỉ lệ hữu ích của một tính năng; hai bề rộng cộng lại bằng 100.
 */
public record FeedbackShare(String feature, String helpfulWidth, String otherWidth,
                            String helpful, String other, boolean empty) {
}
