package resumate.source.Service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;
import resumate.source.DTO.EvaluationResponse;
import resumate.source.DTO.GeminiMessage;
import resumate.source.Model.AiCall;
import resumate.source.Model.AiOutcome;
import resumate.source.Model.AiTask;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewStat;
import resumate.source.Model.InterviewStatus;
import resumate.source.Repository.AiCallRepository;
import resumate.source.Repository.InterviewStatRepository;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Số liệu ghi lại sau mỗi lần gọi AI và mỗi buổi tập.
 */
class UsageStatsTest {

    private final AiCallRepository calls = mock(AiCallRepository.class);
    private final InterviewStatRepository stats = mock(InterviewStatRepository.class);
    private final InterviewStatService service = new InterviewStatService(stats);
    private InterviewStat stat;

    @BeforeEach
    void keepSavedStat() {
        when(stats.save(any())).thenAnswer(call -> {
            stat = call.getArgument(0);
            stat.setId(7L);
            return stat;
        });
        when(stats.findById(7L)).thenAnswer(call -> Optional.of(stat));
    }

    private AiCall callGemini(ResponseCreator response, boolean fails) {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer.bindTo(builder).build().expect(anything()).andRespond(response);
        GeminiClient client = new GeminiClient(builder, new ObjectMapper(), "test-key", "test-model",
                GeminiTestSupport.BASE_URL, new AiCallRecorder(calls));

        if (fails) {
            assertThatThrownBy(() -> client.generateJson(null, List.of(GeminiMessage.user("CV của An")), EvaluationResponse.class))
                    .isInstanceOf(IllegalStateException.class);
        } else {
            client.generateJson(null, List.of(GeminiMessage.user("CV của An")), EvaluationResponse.class);
        }

        ArgumentCaptor<AiCall> saved = ArgumentCaptor.forClass(AiCall.class);
        verify(calls).save(saved.capture());
        return saved.getValue();
    }

    @Test
    void successfulCallKeepsTokensAndTask() {
        String body = GeminiTestSupport.generateContentResponse("{\"evaluationScore\":80}")
                .replaceFirst("\\{", "{\"usageMetadata\":{\"promptTokenCount\":1200,\"candidatesTokenCount\":300,\"thoughtsTokenCount\":50},");

        AiCall call = callGemini(withSuccess(body, MediaType.APPLICATION_JSON), false);

        assertThat(call.getOutcome()).isEqualTo(AiOutcome.SUCCESS);
        assertThat(call.getTask()).isEqualTo(AiTask.CV_EVALUATION);
        assertThat(call.getModel()).isEqualTo("test-model");
        assertThat(call.getInputTokens()).isEqualTo(1200);
        // Token suy nghĩ cũng bị tính tiền như token trả lời.
        assertThat(call.getOutputTokens()).isEqualTo(350);
    }

    @Test
    void rateLimitIsRecorded() {
        assertThat(callGemini(withStatus(HttpStatus.TOO_MANY_REQUESTS), true).getOutcome()).isEqualTo(AiOutcome.RATE_LIMITED);
    }

    @Test
    void lostConnectionIsRecorded() {
        assertThat(callGemini(withException(new IOException("down")), true).getOutcome()).isEqualTo(AiOutcome.UNREACHABLE);
    }

    @Test
    void unreadableAnswerIsRecorded() {
        assertThat(callGemini(withSuccess(GeminiTestSupport.generateContentResponse("not json"), MediaType.APPLICATION_JSON), true)
                .getOutcome()).isEqualTo(AiOutcome.BAD_RESPONSE);
    }

    @Test
    void failureToSaveDoesNotBreakTheAnswer() {
        when(calls.save(any())).thenThrow(new IllegalStateException("db"));
        assertThat(new AiCallRecorder(calls).<String>measure(AiTask.OTHER, "m", usage -> "ok")).isEqualTo("ok");
    }

    @Test
    void interviewIsFollowedFromCreationToResult() {
        InterviewSession session = LiveInterviewTestData.sampleSession();
        session.setCreatedAt(Instant.parse("2026-03-10T02:03:45Z"));

        service.created(session);
        assertThat(stat.getCreatedAt()).isEqualTo(Instant.parse("2026-03-10T02:03:00Z"));
        assertThat(stat.getQuestionCount()).isEqualTo(3);

        session.setStatus(InterviewStatus.IN_PROGRESS);
        session.setStartedAt(Instant.parse("2026-03-10T02:05:10Z"));
        service.entered(session);
        assertThat(stat.getEnteredAt()).isEqualTo(Instant.parse("2026-03-10T02:05:00Z"));

        session.setStatus(InterviewStatus.REPORT_READY);
        session.setEndedAt(Instant.parse("2026-03-10T02:15:10Z"));
        service.ended(session);
        assertThat(stat.getDurationSeconds()).isEqualTo(600);
        assertThat(stat.getResultAt()).isNotNull();
        assertThat(stat.isFinished()).isFalse();
    }

    @Test
    void interviewReadFromHistoryIsNotCounted() {
        InterviewSession session = LiveInterviewTestData.sampleSession();
        session.setStartedAt(Instant.now());
        service.entered(session);
        verify(stats, never()).save(any());
    }
}
