package resumate.source.Service.llm;

import resumate.source.Service.AiCallRecorder;
import resumate.source.Repository.AiCallRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import resumate.source.DTO.CoachTurnResult;
import resumate.source.DTO.EvaluationResponse;
import resumate.source.DTO.GeminiMessage;
import resumate.source.DTO.TextTurnResult;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.CoachingNotebook;
import resumate.source.Model.InterviewPlan;
import resumate.source.Model.InterviewReport;
import resumate.source.Service.ml.MlTestSupport;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class LocalLlmProviderTest {

    private MlTestSupport ml;
    private LocalLlmProvider provider;

    @BeforeEach
    void setUp() {
        ml = MlTestSupport.create();
        provider = new LocalLlmProvider(ml.client, MlTestSupport.MAPPER,
                new AiCallRecorder(mock(AiCallRepository.class)));
    }

    @Test
    void everyResultTypeHasItsOwnTask() {
        assertThat(LocalLlmProvider.resolveTask(EvaluationResponse.class)).isEqualTo("cv_jd_eval");
        assertThat(LocalLlmProvider.resolveTask(InterviewPlan.class)).isEqualTo("interview_plan");
        assertThat(LocalLlmProvider.resolveTask(TextTurnResult.class)).isEqualTo("interview_turn");
        assertThat(LocalLlmProvider.resolveTask(InterviewReport.class)).isEqualTo("interview_report");
        assertThat(LocalLlmProvider.resolveTask(CoachTurnResult.class)).isEqualTo("coach_turn");
        assertThat(LocalLlmProvider.resolveTask(CoachingNotebook.class)).isEqualTo("coach_notebook");
        assertThat(provider.supportsCoaching()).isTrue();
        assertThatThrownBy(() -> LocalLlmProvider.resolveTask(String.class))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sendsRolesAndReadsThePlan() {
        ml.server.expect(requestTo("http://ml.test/v2/generate"))
                .andExpect(jsonPath("$.task").value("interview_plan"))
                .andExpect(jsonPath("$.system").value("sys"))
                .andExpect(jsonPath("$.messages[0].role").value("user"))
                .andExpect(jsonPath("$.messages[1].role").value("assistant"))
                .andRespond(withSuccess("""
                        {"provider":"local","task":"interview_plan","content":{
                          "position":"Backend", "level":"JUNIOR", "candidateSummary":"ok", "questions":[]
                        }}
                        """, MediaType.APPLICATION_JSON));

        InterviewPlan plan = provider.generateJson("sys",
                List.of(GeminiMessage.user("cv"), GeminiMessage.model("vâng")), InterviewPlan.class);

        assertThat(plan.getPosition()).isEqualTo("Backend");
        ml.server.verify();
    }

    @Test
    void unknownFieldsAndUnknownEnumsAreTolerated() {
        ml.server.expect(requestTo("http://ml.test/v2/generate"))
                .andRespond(withSuccess("""
                        {"content":{"position":"Backend","extra":1,
                          "questions":[{"question":"Vì sao?","category":"PUZZLE","weight":2}]}}
                        """, MediaType.APPLICATION_JSON));

        InterviewPlan plan = provider.generateJson(null, List.of(GeminiMessage.user("jd")), InterviewPlan.class);

        assertThat(plan.getQuestions()).singleElement().satisfies(question -> {
            assertThat(question.getQuestion()).isEqualTo("Vì sao?");
            assertThat(question.getCategory()).isNull();
        });
    }

    @Test
    void emptyContentIsReportedAsAnAiError() {
        ml.server.expect(requestTo("http://ml.test/v2/generate"))
                .andRespond(withSuccess("{\"content\":null}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> provider.generateJson(null, List.of(GeminiMessage.user("cv")), EvaluationResponse.class))
                .isInstanceOf(AiServiceException.class);
    }
}
