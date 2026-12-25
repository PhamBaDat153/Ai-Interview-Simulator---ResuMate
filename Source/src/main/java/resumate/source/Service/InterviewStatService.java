package resumate.source.Service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewStat;
import resumate.source.Model.InterviewStatus;
import resumate.source.Model.InterviewStyle;
import resumate.source.Model.TurnRole;
import resumate.source.Repository.InterviewStatRepository;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.function.Consumer;

/**
 * Đếm số buổi tập và nơi người dùng dừng lại. Dòng số liệu chỉ nối với buổi tập trong bộ nhớ,
 * không lưu mối nối đó vào cơ sở dữ liệu. Nơi gọi phải giữ khóa (synchronized) trên session.
 */
@Service
public class InterviewStatService {

    private static final Logger log = LoggerFactory.getLogger(InterviewStatService.class);

    private final InterviewStatRepository stats;

    public InterviewStatService(InterviewStatRepository stats) {
        this.stats = stats;
    }

    public void created(InterviewSession session) {
        save(() -> {
            InterviewStat stat = new InterviewStat();
            // Làm tròn tới phút để không dò ngược ra buổi tập trong lịch sử của một người.
            stat.setCreatedAt(minute(session.getCreatedAt()));
            stat.setStyle(session.getConfig().isCoaching() ? InterviewStyle.COACHING : InterviewStyle.SIMULATION);
            stat.setMode(session.getConfig().getMode());
            stat.setLevel(session.getConfig().getLevel());
            stat.setQuestionCount(session.getPlan().getQuestions().size());
            session.setStatId(stats.save(stat).getId());
        });
    }

    public void entered(InterviewSession session) {
        update(session, stat -> stat.setEnteredAt(minute(session.getStartedAt())));
    }

    /**
     * Gọi được nhiều lần: transcript cuối và báo cáo tới sau khi buổi tập đã kết thúc.
     */
    public void ended(InterviewSession session) {
        if (session.getStartedAt() == null || !LiveInterviewRules.isEnded(session)) {
            return;
        }

        update(session, stat -> {
            // Có thể đã chuyển từ giọng nói sang nhắn tin.
            stat.setMode(session.getConfig().getMode());
            stat.setReachedQuestion(LiveInterviewRules.progress(session).getCurrent());
            stat.setAnswerCount((int) session.getTranscript().stream()
                    .filter(turn -> turn.getRole() == TurnRole.CANDIDATE
                            && !LiveInterviewTextService.isButtonMessage(turn.getText()))
                    .count());

            if (session.getEndedAt() != null) {
                stat.setEndedAt(minute(session.getEndedAt()));
                stat.setDurationSeconds((int) Duration.between(session.getStartedAt(), session.getEndedAt()).toSeconds());
            }

            if (stat.getResultAt() == null && session.getStatus() == InterviewStatus.REPORT_READY) {
                stat.setResultAt(minute(Instant.now()));
            }
        });
    }

    private void update(InterviewSession session, Consumer<InterviewStat> change) {
        // Buổi đọc lại từ lịch sử không còn nối với số liệu.
        if (session.getStatId() == null) {
            return;
        }

        save(() -> stats.findById(session.getStatId()).ifPresent(stat -> {
            change.accept(stat);
            stats.save(stat);
        }));
    }

    private static Instant minute(Instant time) {
        return time.truncatedTo(ChronoUnit.MINUTES);
    }

    private static void save(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException exception) {
            log.error("Không ghi được số liệu buổi tập", exception);
        }
    }
}
