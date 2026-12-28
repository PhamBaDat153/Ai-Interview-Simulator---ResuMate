package resumate.source.Service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import resumate.source.DTO.CoachTurnResult;
import resumate.source.DTO.GeminiMessage;
import resumate.source.DTO.LiveAction;
import resumate.source.DTO.LiveMessageResponse;
import resumate.source.DTO.TextTurnResult;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.CoachingCard;
import resumate.source.Model.InterviewLanguage;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.PlannedQuestion;
import resumate.source.Model.TranscriptTurn;
import resumate.source.Model.TurnRole;
import resumate.source.Service.llm.LlmProvider;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Xử lý từng lượt hội thoại ở chế độ nhắn tin: lưu lời ứng viên,
 * gửi system instruction và toàn bộ hội thoại cho AI, lưu lời người phỏng vấn.
 */
@Service
public class LiveInterviewTextService {

    private static final Logger log = LoggerFactory.getLogger(LiveInterviewTextService.class);

    public static final int MAX_MESSAGE_CHARS = 4_000;

    // Khi còn ít hơn số giây này, nhắc người phỏng vấn kết thúc buổi phỏng vấn.
    static final long ONE_MINUTE_WARNING_SECONDS = 60;

    // Lời hiện trong khung chat khi ứng viên bấm nút ở chế độ luyện tập.
    private static final Map<LiveAction, String> BUTTONS_VI = Map.of(
            LiveAction.HINT, "Cho mình một gợi ý.",
            LiveAction.NEXT, "Mình muốn sang câu sau.");
    private static final Map<LiveAction, String> BUTTONS_EN = Map.of(
            LiveAction.HINT, "Could I have a hint?",
            LiveAction.NEXT, "I'd like to move on to the next question.");

    private final LlmProvider llmProvider;
    private final InterviewPromptBuilder promptBuilder;
    private final HistoryService historyService;

    public LiveInterviewTextService(LlmProvider llmProvider,
                                    InterviewPromptBuilder promptBuilder,
                                    HistoryService historyService) {
        this.llmProvider = llmProvider;
        this.promptBuilder = promptBuilder;
        this.historyService = historyService;
    }

    /**
     * Người phỏng vấn chào và hỏi câu đầu tiên (chỉ khi transcript còn trống).
     */
    public void greet(InterviewSession session) {
        synchronized (session) {
            if (!session.getTranscript().isEmpty() || LiveInterviewRules.isEnded(session)) {
                return;
            }

            TextTurnResult result = callModel(session, List.of());
            applyInterviewerTurn(session, result, LiveAction.ANSWER, false, false, Instant.now());
        }
    }

    /**
     * Ứng viên gửi một câu trả lời; trả về lời người phỏng vấn và tiến độ mới.
     */
    public LiveMessageResponse reply(InterviewSession session, String rawText) {
        return reply(session, rawText, LiveAction.ANSWER);
    }

    /**
     * Ở chế độ luyện tập ứng viên còn có thể xin gợi ý hoặc sang câu sau; khi đó không cần nội dung.
     */
    public LiveMessageResponse reply(InterviewSession session, String rawText, LiveAction requested) {

        LiveAction action = requested == null ? LiveAction.ANSWER : requested;
        InterviewLanguage language = session.getConfig().getLanguage();

        if (action != LiveAction.ANSWER && !session.getConfig().isCoaching()) {
            throw new IllegalArgumentException("Chỉ chế độ luyện tập mới có gợi ý và sang câu sau");
        }

        String text = action == LiveAction.ANSWER
                ? promptBuilder.stripSystemTags(rawText)
                : (language == InterviewLanguage.EN ? BUTTONS_EN : BUTTONS_VI).get(action);

        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Câu trả lời không được để trống");
        }

        if (text.length() > MAX_MESSAGE_CHARS) {
            throw new IllegalArgumentException(
                    "Câu trả lời quá dài, vui lòng rút gọn dưới 4.000 ký tự");
        }

        synchronized (session) {
            Instant now = Instant.now();

            if (session.getConfig().getMode() != InterviewMode.TEXT) {
                throw new IllegalStateException("Buổi phỏng vấn này không ở chế độ nhắn tin");
            }

            if (LiveInterviewRules.isEnded(session)) {
                throw new IllegalStateException("Buổi phỏng vấn đã kết thúc");
            }

            if (session.getStartedAt() == null) {
                throw new IllegalStateException("Buổi phỏng vấn chưa bắt đầu");
            }

            long remaining = LiveInterviewRules.remainingSeconds(session, now);
            long candidateTurns = LiveInterviewRules.candidateTurns(session);
            int turnCap = LiveInterviewRules.candidateTurnCap(session.getConfig());

            // Hết giờ hoặc hết lượt: kết thúc mà không gọi AI.
            if (remaining <= 0 || candidateTurns >= turnCap) {
                complete(session, now);
                return response(session, null, true, now);
            }

            session.getTranscript().add(TranscriptTurn.builder()
                    .role(TurnRole.CANDIDATE)
                    .text(text)
                    .timestamp(now)
                    .build());

            boolean lastTurn = candidateTurns + 1 >= turnCap;
            List<String> notes = new ArrayList<>();
            boolean lastAttempt = action == LiveAction.ANSWER && session.getConfig().isCoaching()
                    && session.getCoachingAttempts() >= LiveInterviewRules.MAX_COACHING_ATTEMPTS - 1;

            if (session.getConfig().isCoaching()) {
                session.getPlan().getQuestions().stream()
                        .filter(question -> question.getId().equals(session.getCurrentQuestionId()))
                        .forEach(question -> notes.add(promptBuilder.currentQuestionNote(language, question)));
            }

            switch (action) {
                case HINT -> notes.add(promptBuilder.hintNote(language));
                case NEXT -> notes.add(promptBuilder.nextQuestionNote(language));
                case ANSWER -> {
                    if (lastAttempt) {
                        notes.add(promptBuilder.lastAttemptNote(language));
                    }
                }
            }

            if (lastAttempt || action == LiveAction.NEXT) {
                notes.add(promptBuilder.upcomingQuestionNote(language, nextQuestion(session)));
            }

            if (remaining <= ONE_MINUTE_WARNING_SECONDS) {
                notes.add(promptBuilder.oneMinuteNote(language));
            }

            if (lastTurn) {
                notes.add(promptBuilder.turnLimitNote(language));
            }

            TextTurnResult result;

            try {
                result = callModel(session, notes);
            } catch (RuntimeException exception) {
                // Gọi AI lỗi: bỏ lượt vừa thêm để ứng viên có thể gửi lại.
                session.getTranscript().remove(session.getTranscript().size() - 1);
                throw exception;
            }

            return applyInterviewerTurn(session, result, action, lastAttempt, lastTurn, Instant.now());
        }
    }

    private TextTurnResult callModel(InterviewSession session, List<String> notes) {

        String instruction = promptBuilder.build(session);
        List<GeminiMessage> contents = buildContents(session, notes);
        TextTurnResult result = session.getConfig().isCoaching()
                ? llmProvider.generateJson(instruction, contents, coachTurnSchema(), CoachTurnResult.class)
                : llmProvider.generateJson(instruction, contents, turnSchema(), TextTurnResult.class);

        if (result == null || result.getReply() == null || result.getReply().isBlank()) {
            log.warn("AI trả về lượt phỏng vấn rỗng cho buổi {}", session.getId());
            throw new AiServiceException(
                    "Người phỏng vấn AI chưa phản hồi được. Vui lòng gửi lại.");
        }

        return result;
    }

    private LiveMessageResponse applyInterviewerTurn(InterviewSession session,
                                                     TextTurnResult result,
                                                     LiveAction action,
                                                     boolean lastAttempt,
                                                     boolean forceEnd,
                                                     Instant now) {
        String reply = result.getReply().trim();

        session.getTranscript().add(TranscriptTurn.builder()
                .role(TurnRole.INTERVIEWER)
                .text(reply)
                .timestamp(now)
                .build());

        boolean practised = false;

        if (result instanceof CoachTurnResult coachTurn) {
            practised = applyCoaching(session, coachTurn, action, lastAttempt);
        } else if (LiveInterviewRules.isPlannedQuestion(session, result.getCurrentQuestionId())) {
            session.setCurrentQuestionId(result.getCurrentQuestionId());
        }

        boolean ended = Boolean.TRUE.equals(result.getEnded()) || forceEnd || practised;

        if (ended) {
            complete(session, now);
        }

        return response(session, reply, ended, now);
    }

    /**
     * Máy chủ giữ thứ tự câu hỏi và số lần trả lời: mỗi lượt chỉ tiến tối đa một câu, không lùi;
     * trả lời hết số lần thì sang câu sau dù AI quên đổi ID. Trả về true khi đã xong câu cuối.
     */
    private boolean applyCoaching(InterviewSession session, CoachTurnResult result, LiveAction action,
                                  boolean lastAttempt) {
        List<String> ids = session.getPlan().getQuestions().stream().map(PlannedQuestion::getId).toList();
        int known = ids.indexOf(session.getCurrentQuestionId());
        int current = known;
        boolean moveOn = action == LiveAction.NEXT || lastAttempt && !Boolean.FALSE.equals(result.getAnswered());

        if (known < 0) {
            current = 0;
        } else if (moveOn || ids.indexOf(result.getCurrentQuestionId()) > known) {
            current = Math.min(known + 1, ids.size() - 1);
        }

        if (current != known) {
            session.setCurrentQuestionId(ids.get(current));
            session.setCoachingCard(null);
            session.setCoachingAttempts(0);
        } else if (action == LiveAction.ANSWER && !Boolean.FALSE.equals(result.getAnswered())) {
            session.setCoachingAttempts(session.getCoachingAttempts() + 1);
        }

        session.setCoachingCard(CoachingCard.merge(session.getCoachingCard(), result.getCard()));
        return moveOn && known == ids.size() - 1;
    }

    private PlannedQuestion nextQuestion(InterviewSession session) {
        List<PlannedQuestion> questions = session.getPlan().getQuestions();
        int next = questions.stream().map(PlannedQuestion::getId).toList().indexOf(session.getCurrentQuestionId()) + 1;
        return next < questions.size() ? questions.get(next) : null;
    }

    /**
     * Lượt của ứng viên do bấm nút tạo ra, không phải câu trả lời.
     */
    static boolean isButtonMessage(String text) {
        return BUTTONS_VI.containsValue(text) || BUTTONS_EN.containsValue(text);
    }

    private void complete(InterviewSession session, Instant now) {
        LiveInterviewRules.complete(session, now);
        historyService.saveInterview(session);
    }

    /**
     * Lịch sử gửi cho AI: thông báo bắt đầu, các lượt trong transcript
     * (người phỏng vấn = "model", ứng viên = "user"), kèm thông báo hệ thống ở lượt cuối.
     */
    private List<GeminiMessage> buildContents(InterviewSession session, List<String> notes) {

        List<GeminiMessage> contents = new ArrayList<>();
        contents.add(GeminiMessage.user(promptBuilder.kickoffNote(session.getConfig().getLanguage())));

        for (TranscriptTurn turn : session.getTranscript()) {
            String role = turn.getRole() == TurnRole.INTERVIEWER ? "model" : "user";
            appendMerged(contents, role, turn.getText());
        }

        if (!notes.isEmpty()) {
            appendMerged(contents, "user", String.join("\n", notes));
        }

        return contents;
    }

    /**
     * Gộp các lượt liên tiếp cùng vai trò để hội thoại luôn xen kẽ user/model.
     */
    private void appendMerged(List<GeminiMessage> contents, String role, String text) {
        GeminiMessage last = contents.get(contents.size() - 1);

        if (last.getRole().equals(role)) {
            last.setText(last.getText() + "\n\n" + text);
        } else {
            contents.add(new GeminiMessage(role, text));
        }
    }

    private LiveMessageResponse response(InterviewSession session, String reply,
                                         boolean ended, Instant now) {
        return LiveMessageResponse.builder()
                .reply(reply)
                .progress(LiveInterviewRules.progress(session))
                .ended(ended)
                .remainingSeconds(LiveInterviewRules.remainingSeconds(session, now))
                .coaching(LiveInterviewRules.coaching(session))
                .build();
    }

    private Map<String, Object> coachTurnSchema() {
        Map<String, Object> string = Map.of("type", "STRING");
        Map<String, Object> bool = Map.of("type", "BOOLEAN");

        return Map.of(
                "type", "OBJECT",
                "properties", Map.of(
                        "reply", string,
                        "currentQuestionId", string,
                        "ended", bool,
                        "answered", bool,
                        "card", Map.of(
                                "type", "OBJECT",
                                "properties", Map.of(
                                        "goal", string,
                                        "outline", Map.of("type", "ARRAY", "items", string),
                                        "focus", string,
                                        "starter", string),
                                "required", List.of("goal", "outline", "focus", "starter"))),
                "required", List.of("reply", "currentQuestionId", "ended", "answered", "card"));
    }

    private Map<String, Object> turnSchema() {
        return Map.of(
                "type", "OBJECT",
                "properties", Map.of(
                        "reply", Map.of("type", "STRING"),
                        "currentQuestionId", Map.of("type", "STRING"),
                        "ended", Map.of("type", "BOOLEAN")),
                "required", List.of("reply", "currentQuestionId", "ended"));
    }
}
