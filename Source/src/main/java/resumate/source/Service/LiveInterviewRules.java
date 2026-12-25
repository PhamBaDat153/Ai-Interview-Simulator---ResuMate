package resumate.source.Service;

import resumate.source.DTO.CoachingState;
import resumate.source.DTO.InterviewProgress;
import resumate.source.Model.InterviewConfig;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewStatus;
import resumate.source.Model.PlannedQuestion;
import resumate.source.Model.TurnRole;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Các quy tắc dùng chung của buổi phỏng vấn: thời gian, tiến độ, giới hạn lượt, trạng thái.
 * Nơi gọi phải giữ khóa (synchronized) trên session khi đọc/ghi transcript.
 */
public final class LiveInterviewRules {

    // Luyện tập: số lần trả lời tối đa cho một câu (lần đầu và hai lần trả lời lại).
    public static final int MAX_COACHING_ATTEMPTS = 3;
    // Các lần trả lời, ba mức gợi ý, "sang câu sau" và một lần hỏi lại.
    private static final int COACHING_TURNS_PER_QUESTION = MAX_COACHING_ATTEMPTS + 5;

    private LiveInterviewRules() {
    }

    /**
     * Số giây còn lại; đồng hồ bắt đầu khi ứng viên vào phòng lần đầu.
     */
    public static long remainingSeconds(InterviewSession session, Instant now) {
        long total = session.getConfig().getDurationMinutes() * 60L;

        if (session.getStartedAt() == null) {
            return total;
        }

        long elapsed = Duration.between(session.getStartedAt(), now).getSeconds();
        return Math.max(0, total - elapsed);
    }

    /**
     * Số lượt trả lời tối đa của ứng viên ở chế độ nhắn tin.
     */
    public static int candidateTurnCap(InterviewConfig config) {
        if (config.isCoaching()) {
            return config.getQuestionCount() * COACHING_TURNS_PER_QUESTION + 4;
        }

        return config.getQuestionCount() * (config.getMaxFollowUps() + 2) + 4;
    }

    public static long candidateTurns(InterviewSession session) {
        return session.getTranscript().stream()
                .filter(turn -> turn.getRole() == TurnRole.CANDIDATE)
                .count();
    }

    public static boolean isPlannedQuestion(InterviewSession session, String questionId) {
        return questionId != null && session.getPlan().getQuestions().stream()
                .anyMatch(question -> question.getId().equals(questionId));
    }

    public static boolean isEnded(InterviewSession session) {
        return session.getStatus() == InterviewStatus.COMPLETED
                || session.getStatus() == InterviewStatus.REPORT_READY
                || session.getStatus() == InterviewStatus.FAILED;
    }

    /**
     * Đánh dấu buổi phỏng vấn đã kết thúc (gọi nhiều lần vẫn an toàn).
     * Thời điểm kết thúc không vượt quá giờ hết hạn, kể cả khi ứng viên quay lại muộn hơn.
     */
    public static void complete(InterviewSession session, Instant now) {
        if (!isEnded(session)) {
            session.setStatus(InterviewStatus.COMPLETED);
        }

        if (session.getEndedAt() == null) {
            Instant deadline = session.getStartedAt() == null ? now : session.getStartedAt()
                    .plus(Duration.ofMinutes(session.getConfig().getDurationMinutes()));
            session.setEndedAt(now.isAfter(deadline) ? deadline : now);
        }
    }

    /**
     * Thẻ hướng dẫn và lần trả lời sắp tới; null ở chế độ phỏng vấn thử.
     */
    public static CoachingState coaching(InterviewSession session) {
        if (!session.getConfig().isCoaching()) {
            return null;
        }

        return new CoachingState(session.getCoachingCard(),
                Math.min(session.getCoachingAttempts() + 1, MAX_COACHING_ATTEMPTS), MAX_COACHING_ATTEMPTS);
    }

    public static InterviewProgress progress(InterviewSession session) {
        List<PlannedQuestion> questions = session.getPlan().getQuestions();
        int current = 0;

        for (int index = 0; index < questions.size(); index++) {
            if (questions.get(index).getId().equals(session.getCurrentQuestionId())) {
                current = index + 1;
                break;
            }
        }

        return InterviewProgress.builder()
                .current(current)
                .total(questions.size())
                .currentQuestionId(session.getCurrentQuestionId())
                .build();
    }
}
