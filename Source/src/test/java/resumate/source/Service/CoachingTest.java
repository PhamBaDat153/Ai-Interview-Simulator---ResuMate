package resumate.source.Service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import resumate.source.DTO.CoachTurnResult;
import resumate.source.DTO.CoachingNotebookView;
import resumate.source.DTO.CoachingState;
import resumate.source.DTO.GeminiMessage;
import resumate.source.DTO.LiveAction;
import resumate.source.DTO.LiveMessageResponse;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.CoachingCard;
import resumate.source.Model.CoachingNote;
import resumate.source.Model.CoachingNotebook;
import resumate.source.Model.InterviewLanguage;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewStatus;
import resumate.source.Model.InterviewStyle;
import resumate.source.Model.TranscriptTurn;
import resumate.source.Model.TurnRole;
import resumate.source.Service.llm.LlmProvider;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Chế độ luyện tập: thứ tự câu hỏi, số lần trả lời lại, thẻ hướng dẫn, gợi ý và sổ tay.
 */
class CoachingTest {

    private LlmProvider llm;
    private HistoryService history;
    private InterviewPromptBuilder prompts;
    private LiveInterviewTextService service;
    private InterviewSession session;

    @BeforeEach
    void setUp() {
        llm = mock(LlmProvider.class);
        history = mock(HistoryService.class);
        prompts = new InterviewPromptBuilder();
        service = new LiveInterviewTextService(llm, prompts, history);

        session = LiveInterviewTestData.sampleSession();
        session.getConfig().setStyle(InterviewStyle.COACHING);
        session.getConfig().setMode(InterviewMode.TEXT);
        session.setStartedAt(Instant.now());
        session.setStatus(InterviewStatus.IN_PROGRESS);
        session.setCurrentQuestionId("q1");
    }

    private void aiReplies(String questionId, Boolean answered, CoachingCard card) {
        CoachTurnResult turn = new CoachTurnResult();
        turn.setReply("Hãy kể việc bạn tự làm.");
        turn.setCurrentQuestionId(questionId);
        turn.setEnded(false);
        turn.setAnswered(answered);
        turn.setCard(card);
        when(llm.generateJson(any(), any(), any(), eq(CoachTurnResult.class))).thenReturn(turn);
    }

    private String lastMessageToAi() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<GeminiMessage>> contents = ArgumentCaptor.forClass(List.class);
        verify(llm, org.mockito.Mockito.atLeastOnce())
                .generateJson(any(), contents.capture(), any(), eq(CoachTurnResult.class));
        return contents.getValue().getLast().getText();
    }

    @Test
    void theCoachMayExplainButNeverScoresOrInvents() {
        String prompt = prompts.build(session);

        assertThat(prompt).contains("người hướng dẫn", "Không cho điểm", "không bịa", "[số liệu của bạn]", "\"card\"")
                .doesNotContain("Không bao giờ tiết lộ kế hoạch", "mark_question");

        session.getConfig().setMode(InterviewMode.VOICE);
        assertThat(prompts.build(session)).contains("show_guidance", "mark_question", "end_interview")
                .doesNotContain("\"card\":");

        session.getConfig().setLanguage(InterviewLanguage.EN);
        assertThat(prompts.build(session)).contains("interview coach", "No scores", "NEVER invent", "show_guidance");
    }

    @Test
    void retriesAreCountedAndTheLastOneIsAnnounced() {
        aiReplies("q1", true, null);

        assertThat(service.reply(session, "Em sửa truy vấn").getCoaching().getAttempt()).isEqualTo(2);
        assertThat(lastMessageToAi()).contains("Câu đang luyện q1").doesNotContain("chỉ còn một lần");
        assertThat(service.reply(session, "Em dùng EXPLAIN").getCoaching().getAttempt()).isEqualTo(3);

        aiReplies("q2", true, null);
        CoachingState next = service.reply(session, "Từ 5 giây còn 1 giây").getCoaching();

        assertThat(lastMessageToAi()).contains("chỉ còn một lần");
        assertThat(session.getCurrentQuestionId()).isEqualTo("q2");
        assertThat(next.getAttempt()).isEqualTo(1);
    }

    @Test
    void theLastAttemptNamesTheNextQuestionAndMovesOnEvenWhenTheAiForgets() {
        session.setCoachingAttempts(2);
        aiReplies("q1", false, null);
        assertThat(service.reply(session, "Ý bạn là sao ạ?").getProgress().getCurrent()).isEqualTo(1);

        aiReplies("q1", true, null);
        assertThat(service.reply(session, "Em thêm index").getProgress().getCurrent()).isEqualTo(2);
        assertThat(lastMessageToAi()).contains("Câu hỏi chính tiếp theo là q2", "currentQuestionId");
        assertThat(session.getCoachingAttempts()).isZero();
    }

    @Test
    void theSessionEndsAfterTheLastQuestion() {
        session.setCurrentQuestionId("q3");
        session.setCoachingAttempts(2);
        aiReplies("q3", true, null);

        assertThat(service.reply(session, "Em thêm index").isEnded()).isTrue();
        assertThat(lastMessageToAi()).contains("Đây là câu cuối");
    }

    @Test
    void askingBackIsNotAnAttempt() {
        aiReplies("q1", false, null);

        assertThat(service.reply(session, "Bạn hỏi về dự án nào ạ?").getCoaching().getAttempt()).isEqualTo(1);
    }

    @Test
    void hintsKeepTheQuestionAndFillTheCardStepByStep() {
        aiReplies("q1", false, new CoachingCard("Cách bạn tìm lỗi", List.of(), "", ""));
        service.reply(session, null, LiveAction.HINT);
        assertThat(lastMessageToAi()).contains("Cho mình một gợi ý.", "mức gợi ý tiếp theo");

        aiReplies("q1", false, new CoachingCard("", List.of("Bối cảnh", " ", "Việc bạn làm"), "Nêu công cụ", ""));
        CoachingState state = service.reply(session, null, LiveAction.HINT).getCoaching();

        assertThat(state.getAttempt()).isEqualTo(1);
        assertThat(state.getCard()).isEqualTo(new CoachingCard(
                "Cách bạn tìm lỗi", List.of("Bối cảnh", "Việc bạn làm"), "Nêu công cụ", null));
    }

    @Test
    void nextMovesExactlyOneQuestionAndClearsTheCard() {
        session.setCoachingCard(new CoachingCard("Cũ", List.of("Cũ"), "Cũ", "Cũ"));
        session.setCoachingAttempts(2);

        // AI quên đổi ID câu hỏi: máy chủ vẫn chuyển sang câu sau.
        aiReplies("q1", false, new CoachingCard("Mới", List.of(), "", ""));
        LiveMessageResponse response = service.reply(session, null, LiveAction.NEXT);

        assertThat(response.getProgress().getCurrent()).isEqualTo(2);
        assertThat(response.getCoaching().getCard()).isEqualTo(new CoachingCard("Mới", null, null, null));
        assertThat(response.getCoaching().getAttempt()).isEqualTo(1);
    }

    @Test
    void theAiCanNeitherSkipNorRepeatQuestions() {
        aiReplies("q3", true, null);
        assertThat(service.reply(session, "Trả lời").getProgress().getCurrent()).isEqualTo(2);

        aiReplies("q1", true, null);
        assertThat(service.reply(session, "Trả lời").getProgress().getCurrent()).isEqualTo(2);
    }

    @Test
    void aFailedTurnCanBeSentAgain() {
        when(llm.generateJson(any(), any(), any(), eq(CoachTurnResult.class)))
                .thenThrow(new AiServiceException("Bận"));

        assertThatThrownBy(() -> service.reply(session, null, LiveAction.HINT)).isInstanceOf(AiServiceException.class);
        assertThat(session.getTranscript()).isEmpty();
        assertThat(session.getCoachingAttempts()).isZero();
    }

    @Test
    void simulationsHaveNeitherHintsNorAGuide() {
        session.getConfig().setStyle(InterviewStyle.SIMULATION);

        assertThatThrownBy(() -> service.reply(session, null, LiveAction.HINT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(LiveInterviewRules.coaching(session)).isNull();
        verifyNoInteractions(llm);
    }

    @Test
    void theVoiceTokenOffersTheGuidanceToolOnlyWhenCoaching() {
        LiveTokenService tokens = new LiveTokenService(mock(GeminiClient.class), prompts, "live", "v1beta");
        session.getConfig().setMode(InterviewMode.VOICE);
        assertThat(tokens.buildSetup(session).get("tools").toString()).contains("show_guidance");

        session.getConfig().setStyle(InterviewStyle.SIMULATION);
        assertThat(tokens.buildSetup(session).get("tools").toString()).doesNotContain("show_guidance");
    }

    @Test
    void explainingDoesNotMoveAVoiceSessionForward() {
        var questions = List.of(LiveInterviewTestData.question("q1", "Kể về dự án gần nhất"),
                LiveInterviewTestData.question("q2", "Tối ưu truy vấn SQL chậm bằng index như thế nào"));
        var turns = List.of(new TranscriptTurn(TurnRole.INTERVIEWER,
                "Bạn thử nêu truy vấn SQL nào chậm trong dự án", Instant.now()));

        assertThat(QuestionTracker.currentIndex(questions, turns, 0)).isEqualTo(1);
        assertThat(QuestionTracker.currentIndex(questions, turns, 0, QuestionTracker.COACHING_MIN_OVERLAP)).isZero();
    }

    @Test
    void theNotebookIsWrittenOnceAndCoversEveryQuestion() {
        CoachingNotebookService notebooks = new CoachingNotebookService(llm, history);
        session.setStatus(InterviewStatus.COMPLETED);
        session.getTranscript().add(new TranscriptTurn(TurnRole.CANDIDATE, "Cho mình một gợi ý.", Instant.now()));
        assertThat(notebooks.getOrCreate(session).insufficientData()).isTrue();
        verifyNoInteractions(llm);

        session.getTranscript().add(new TranscriptTurn(TurnRole.CANDIDATE, "Em làm ShopX", Instant.now()));
        when(llm.generateJson(any(), any(), any(), eq(CoachingNotebook.class))).thenReturn(new CoachingNotebook(
                List.of(new CoachingNote("q1", "AI viết lại", "Em làm ShopX", "Em làm [phần của bạn]", null, "Nêu vai trò"),
                        new CoachingNote("q99", "x", "x", "x", null, "x")),
                List.of("Tập nêu số liệu", " ")));

        CoachingNotebookView view = notebooks.getOrCreate(session);
        notebooks.getOrCreate(session);

        verify(llm, times(1)).generateJson(any(), any(), any(), eq(CoachingNotebook.class));
        verify(history).saveInterview(session);
        assertThat(view.notebook().getNotes()).extracting(CoachingNote::getQuestionId).containsExactly("q1", "q2", "q3");
        assertThat(view.notebook().getNotes().getFirst().getQuestion()).isEqualTo("Hãy kể về dự án Spring Boot gần nhất?");
        assertThat(view.notebook().getNotes().get(1).getFirstAnswer()).isEmpty();
        assertThat(view.notebook().getNextSteps()).containsExactly("Tập nêu số liệu");
    }

    @Test
    void sessionsSurviveTheHistoryAndOldOnesStaySimulations() {
        JsonMapper mapper = JsonMapper.builder().build();
        session.setCoachingCard(new CoachingCard("Mục tiêu", List.of("A"), null, null));

        String json = mapper.writeValueAsString(session);
        assertThat(mapper.readValue(json, InterviewSession.class).getConfig().isCoaching()).isTrue();
        assertThat(mapper.readValue(json, InterviewSession.class).getCoachingCard()).isEqualTo(session.getCoachingCard());

        // Bản lưu trước khi có chế độ luyện tập không có các trường này.
        ObjectNode old = (ObjectNode) mapper.readTree(json);
        old.remove(List.of("coachingCard", "coachingAttempts", "coachingNotebook"));
        ((ObjectNode) old.get("config")).remove("style");
        InterviewSession restored = mapper.readValue(old.toString(), InterviewSession.class);

        assertThat(restored.getConfig().getStyle()).isEqualTo(InterviewStyle.SIMULATION);
        assertThat(restored.getCoachingAttempts()).isZero();
    }
}
