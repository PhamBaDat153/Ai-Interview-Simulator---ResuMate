package resumate.source.Service;

import org.springframework.stereotype.Service;
import resumate.source.DTO.InterviewProgress;
import resumate.source.DTO.LiveRoomState;
import resumate.source.DTO.TranscriptSyncRequest;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewNotFoundException;
import resumate.source.Model.InterviewOwner;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewStatus;
import resumate.source.Model.PlannedQuestion;
import resumate.source.Model.TranscriptTurn;
import resumate.source.Repository.InterviewSessionRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Vòng đời của buổi phỏng vấn: kiểm tra quyền truy cập, bắt đầu, đồng bộ transcript, kết thúc.
 */
@Service
public class LiveInterviewSessionService {

    static final int MAX_TRANSCRIPT_TURNS = 600;
    static final int MAX_TURN_CHARS = 5_000;

    private final InterviewSessionRepository repository;
    private final HistoryService historyService;
    private final LiveInterviewTextService textService;
    private final InterviewStatService stats;

    public LiveInterviewSessionService(InterviewSessionRepository repository,
                                       HistoryService historyService,
                                       LiveInterviewTextService textService,
                                       InterviewStatService stats) {
        this.repository = repository;
        this.historyService = historyService;
        this.textService = textService;
        this.stats = stats;
    }

    /**
     * Lấy buổi phỏng vấn nếu nó thuộc về người đang yêu cầu, nếu không coi như không tồn tại.
     * Buổi cũ của người dùng đã đăng nhập được đọc lại từ lịch sử.
     */
    public InterviewSession getOwned(String id, InterviewOwner owner) {
        return repository.findOwned(id, owner)
                .or(() -> repository.findById(id).isPresent()
                        ? Optional.empty()
                        : historyService.restoreInterview(id, owner.userId()))
                .orElseThrow(InterviewNotFoundException::new);
    }

    /**
     * Ứng viên vào phòng: bắt đầu đồng hồ (chỉ lần đầu) và, ở chế độ nhắn tin, để người phỏng vấn
     * chào và hỏi câu đầu tiên. Gọi lại khi tải lại trang vẫn an toàn.
     */
    public LiveRoomState start(InterviewSession session) {
        synchronized (session) {
            completeIfTimeUp(session);

            // AI chưa chào được (lỗi hoặc đang bận) thì đồng hồ chưa chạy, ứng viên thử lại được.
            if (session.getConfig().getMode() == InterviewMode.TEXT) {
                textService.greet(session);
            }

            if (!LiveInterviewRules.isEnded(session) && session.getStartedAt() == null) {
                session.setStartedAt(Instant.now());
                session.setStatus(InterviewStatus.IN_PROGRESS);
                stats.entered(session);
            }

            return state(session);
        }
    }

    /**
     * Chuyển sang nhắn tin, ví dụ khi trình duyệt không dùng được micro. Giữ nguyên bộ câu hỏi và transcript.
     */
    public void switchToText(InterviewSession session) {
        synchronized (session) {
            if (LiveInterviewRules.isEnded(session)) {
                throw new IllegalStateException("Buổi phỏng vấn đã kết thúc");
            }

            session.getConfig().setMode(InterviewMode.TEXT);
            session.getConfig().setVoiceName(null);
        }
    }

    public LiveRoomState state(InterviewSession session) {
        synchronized (session) {
            Instant now = Instant.now();

            return LiveRoomState.builder()
                    .turns(List.copyOf(session.getTranscript()))
                    .progress(LiveInterviewRules.progress(session))
                    .remainingSeconds(LiveInterviewRules.remainingSeconds(session, now))
                    .ended(LiveInterviewRules.isEnded(session)
                            || LiveInterviewRules.remainingSeconds(session, now) <= 0)
                    .coaching(LiveInterviewRules.coaching(session))
                    .build();
        }
    }

    /**
     * Kết thúc buổi phỏng vấn đã hết giờ (ví dụ ứng viên đóng tab rồi quay lại sau).
     */
    public void completeIfTimeUp(InterviewSession session) {
        synchronized (session) {
            Instant now = Instant.now();

            if (!LiveInterviewRules.isEnded(session)
                    && LiveInterviewRules.remainingSeconds(session, now) <= 0) {
                LiveInterviewRules.complete(session, now);
                historyService.saveInterview(session);
            }
        }
    }

    public void finish(InterviewSession session) {
        synchronized (session) {
            LiveInterviewRules.complete(session, Instant.now());
            historyService.saveInterview(session);
        }
    }

    /**
     * Thay transcript đã lưu bằng bản trình duyệt gửi lên, rồi trả về tiến độ mới nhất.
     */
    public InterviewProgress syncTranscript(InterviewSession session, TranscriptSyncRequest request) {

        if (request == null || request.getTurns() == null) {
            throw new IllegalArgumentException("Transcript không được để trống");
        }

        if (request.getTurns().size() > MAX_TRANSCRIPT_TURNS) {
            throw new IllegalArgumentException("Transcript quá dài");
        }

        Instant now = Instant.now();
        List<TranscriptTurn> turns = new ArrayList<>();

        for (TranscriptTurn turn : request.getTurns()) {
            if (turn == null || turn.getRole() == null
                    || turn.getText() == null || turn.getText().isBlank()) {
                continue;
            }

            String text = turn.getText().trim();

            turns.add(TranscriptTurn.builder()
                    .role(turn.getRole())
                    .text(text.length() > MAX_TURN_CHARS ? text.substring(0, MAX_TURN_CHARS) : text)
                    .timestamp(turn.getTimestamp() == null ? now : turn.getTimestamp())
                    .build());
        }

        synchronized (session) {
            // Ở chế độ nhắn tin máy chủ tự ghi transcript, trình duyệt không được ghi đè.
            if (session.getConfig().getMode() == InterviewMode.TEXT) {
                throw new IllegalStateException("Buổi phỏng vấn này không ở chế độ giọng nói");
            }

            if (session.getStatus() == InterviewStatus.REPORT_READY) {
                throw new IllegalStateException("Báo cáo đã được tạo, không thể cập nhật transcript");
            }

            session.setTranscript(turns);

            updateCurrentQuestion(session, request.getCurrentQuestionId());

            // Transcript cuối có thể tới sau khi buổi phỏng vấn đã hết giờ (buổi chưa kết thúc thì bỏ qua).
            historyService.saveInterview(session);
            return LiveInterviewRules.progress(session);
        }
    }

    /**
     * Lấy câu xa nhất giữa câu đã lưu, câu AI báo qua mark_question và câu nhận ra từ lời thoại.
     */
    private void updateCurrentQuestion(InterviewSession session, String reportedQuestionId) {
        List<String> ids = session.getPlan().getQuestions().stream().map(PlannedQuestion::getId).toList();
        int known = Math.max(ids.indexOf(session.getCurrentQuestionId()), ids.indexOf(reportedQuestionId));
        int current = QuestionTracker.currentIndex(
                session.getPlan().getQuestions(), session.getTranscript(), known,
                session.getConfig().isCoaching()
                        ? QuestionTracker.COACHING_MIN_OVERLAP
                        : QuestionTracker.MIN_OVERLAP);

        if (current >= 0) {
            session.setCurrentQuestionId(ids.get(current));
        }
    }
}
