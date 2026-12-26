package resumate.source.Controller;

import resumate.source.Service.SettingsService;
import resumate.source.Repository.AppSettingRepository;
import resumate.source.Service.AuditService;
import resumate.source.Service.PracticeService;
import resumate.source.Service.ProfileService;
import resumate.source.Service.UsageLimits;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import resumate.source.Model.InterviewOwner;
import resumate.source.Service.AccountService;
import resumate.source.Service.GoogleAccountService;
import resumate.source.Service.HistoryService;
import org.springframework.context.annotation.Import;
import resumate.source.Configuration.LoginSuccessHandler;
import resumate.source.Configuration.SecurityConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import resumate.source.DTO.CoachingNotebookView;
import resumate.source.DTO.CreateInterviewSessionRequest;
import resumate.source.DTO.InterviewProgress;
import resumate.source.DTO.LiveReportView;
import resumate.source.DTO.LiveRoomState;
import resumate.source.Model.CompetencyScore;
import resumate.source.Model.InterviewMetrics;
import resumate.source.Model.InterviewReport;
import resumate.source.Model.QuestionAssessment;
import resumate.source.Model.Verdict;
import resumate.source.Model.LocalAccountPrincipal;
import resumate.source.Model.UserAccount;
import resumate.source.Model.InterviewConfig;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewNotFoundException;
import resumate.source.Model.InterviewPlan;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.CoachingNote;
import resumate.source.Model.CoachingNotebook;
import resumate.source.Model.InterviewStatus;
import resumate.source.Model.InterviewStyle;
import resumate.source.Model.PlannedQuestion;
import resumate.source.Service.CoachingNotebookService;
import resumate.source.Service.InterviewConfigMapper;
import resumate.source.Service.InterviewMetricsCalculator;
import resumate.source.Service.InterviewPromptBuilder;
import resumate.source.Service.InterviewReportService;
import resumate.source.Service.LiveInterviewSessionService;
import resumate.source.Service.LiveInterviewSetupService;

import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@WebMvcTest(LiveInterviewPageController.class)
@Import({SecurityConfiguration.class, LoginSuccessHandler.class, UsageLimits.class, SettingsService.class})
class LiveInterviewPageControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AuditService auditService;
    @MockitoBean
    private HistoryService historyService;

    @MockitoBean
    private GoogleAccountService googleAccountService;

    @MockitoBean
    private AccountService accountService;

    @MockitoBean
    private ProfileService profileService;

    @MockitoBean
    private AppSettingRepository appSettings;

    @MockitoBean
    private LiveInterviewSetupService setupService;

    @MockitoBean
    private LiveInterviewSessionService sessionService;

    @MockitoBean
    private InterviewReportService reportService;

    @MockitoBean
    private CoachingNotebookService notebookService;

    @MockitoBean
    private InterviewMetricsCalculator metricsCalculator;

    @MockitoBean
    private InterviewPromptBuilder promptBuilder;

    @MockitoBean
    private PracticeService practiceService;

    @BeforeEach
    void guestsHaveNoPracticeProfile() {
        when(practiceService.newInterviewForm(any(), anyBoolean()))
                .thenReturn(CreateInterviewSessionRequest.withDefaults());
        when(setupService.voiceAvailable()).thenReturn(true);
    }

    private InterviewSession session(String id, String owner) {
        InterviewConfig config = new InterviewConfigMapper()
                .toConfig(CreateInterviewSessionRequest.withDefaults());

        return InterviewSession.builder()
                .id(id)
                .ownerSessionId(owner)
                .config(config)
                .plan(InterviewPlan.builder()
                        .position("Backend Developer")
                        .candidateSummary("Ứng viên có 2 năm Spring Boot")
                        .questions(List.of(PlannedQuestion.builder()
                                .id("q1").question("SECRET-QUESTION-TEXT").build()))
                        .build())
                .status(InterviewStatus.CREATED)
                .build();
    }

    @Test
    void setupPageRendersWithDefaults() throws Exception {
        mockMvc.perform(get("/interview/live/setup"))
                .andExpect(status().isOk())
                .andExpect(view().name("liveSetup"))
                .andExpect(model().attributeExists("form"))
                .andExpect(content().string(containsString("Tạo buổi phỏng vấn thử với AI")));
    }

    @Test
    void coachingIsOfferedOnlyWhenTheModelSupportsIt() throws Exception {
        mockMvc.perform(get("/interview/live/setup"))
                .andExpect(content().string(not(containsString("value=\"COACHING\""))));

        when(setupService.coachingAvailable()).thenReturn(true);
        mockMvc.perform(get("/interview/live/setup").param("style", "COACHING"))
                .andExpect(content().string(containsString("Luyện tập có hướng dẫn")))
                .andExpect(content().string(containsString("value=\"COACHING\" id=\"style2\" name=\"style\" checked")));
    }

    @Test
    void coachingRoomsShowTheGuideInBothModes() throws Exception {
        InterviewSession session = session("abc", "owner");
        session.getConfig().setStyle(InterviewStyle.COACHING);
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);

        for (InterviewMode mode : InterviewMode.values()) {
            session.getConfig().setMode(mode);
            mockMvc.perform(get("/interview/live/abc/room"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("data-guide")))
                    .andExpect(content().string(containsString("data-hint-button")))
                    .andExpect(content().string(containsString("data-next-button")))
                    .andExpect(content().string(containsString("Người hướng dẫn")))
                    .andExpect(content().string(not(containsString("Người phỏng vấn"))))
                    .andExpect(content().string(not(containsString("SECRET-QUESTION-TEXT"))));
        }
    }

    @Test
    void coachingEndsWithANotebookInsteadOfAScore() throws Exception {
        InterviewSession session = session("abc", "owner");
        session.getConfig().setStyle(InterviewStyle.COACHING);
        session.setStatus(InterviewStatus.COMPLETED);
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);
        when(sessionService.state(session)).thenReturn(LiveRoomState.builder().turns(List.of()).build());
        when(notebookService.getOrCreate(session)).thenReturn(new CoachingNotebookView(new CoachingNotebook(
                List.of(new CoachingNote("q1", "Kể về dự án?", "Em làm ShopX", "Em giảm thời gian còn [số liệu]",
                        List.of("Bối cảnh"), "Nêu việc bạn tự làm")), List.of("Tập nêu số liệu")), false));

        mockMvc.perform(get("/interview/live/abc/report"))
                .andExpect(status().isOk())
                .andExpect(view().name("coachingNotebook"))
                .andExpect(content().string(containsString("Em giảm thời gian còn [số liệu]")))
                .andExpect(content().string(containsString("Tập nêu số liệu")))
                .andExpect(content().string(containsString("value=\"COACHING_NOTEBOOK\"")))
                .andExpect(content().string(containsString("style=SIMULATION")))
                .andExpect(content().string(not(containsString("/100"))));
        verify(reportService, never()).getOrCreateReport(any());

        when(notebookService.getOrCreate(session)).thenThrow(new IllegalStateException("AI đang bận"));
        mockMvc.perform(get("/interview/live/abc/report"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("AI đang bận")));
    }

    @Test
    void validSubmitRedirectsToLobby() throws Exception {
        when(setupService.create(any(), any())).thenReturn(session("abc", "owner"));

        mockMvc.perform(multipart("/interview/live/setup").with(csrf())
                        .param("cvText", "CV")
                        .param("jdText", "JD")
                        .param("level", "JUNIOR")
                        .param("questionCount", "5"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/interview/live/abc"));
    }

    @Test
    void serviceErrorReRendersFormWithUserInput() throws Exception {
        when(setupService.create(any(), any()))
                .thenThrow(new IllegalArgumentException("Mô tả công việc không được để trống"));

        mockMvc.perform(multipart("/interview/live/setup").with(csrf())
                        .param("cvText", "Kinh nghiệm Spring Boot 3 năm")
                        .param("targetPosition", "Java Developer"))
                .andExpect(status().isOk())
                .andExpect(view().name("liveSetup"))
                .andExpect(model().attribute("error", "Mô tả công việc không được để trống"))
                .andExpect(content().string(containsString("Kinh nghiệm Spring Boot 3 năm")))
                .andExpect(content().string(containsString("Java Developer")));
    }

    @Test
    void invalidEnumValueShowsErrorWithoutCallingService() throws Exception {
        mockMvc.perform(multipart("/interview/live/setup").with(csrf())
                        .param("cvText", "CV")
                        .param("level", "CEO"))
                .andExpect(status().isOk())
                .andExpect(view().name("liveSetup"))
                .andExpect(model().attribute("error", containsString("không hợp lệ")));

        verify(setupService, never()).create(any(), any());
    }

    @Test
    void uploadErrorParamShowsMessage() throws Exception {
        mockMvc.perform(get("/interview/live/setup").param("uploadError", ""))
                .andExpect(status().isOk())
                .andExpect(model().attribute("error", containsString("5MB")));
    }

    @Test
    void lobbyShowsSettingsButNeverQuestions() throws Exception {
        MockHttpSession httpSession = new MockHttpSession();
        when(sessionService.getOwned("abc", new InterviewOwner(httpSession.getId(), null)))
                .thenReturn(session("abc", httpSession.getId()));

        mockMvc.perform(get("/interview/live/abc").session(httpSession))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("data-mic-check"))))
                .andExpect(view().name("liveLobby"))
                .andExpect(content().string(containsString("Backend Developer")))
                .andExpect(content().string(not(containsString("SECRET-QUESTION-TEXT"))));
    }

    @Test
    void lobbyOfAnotherSessionReturns404() throws Exception {
        when(sessionService.getOwned(eq("abc"), any()))
                .thenThrow(new InterviewNotFoundException());

        mockMvc.perform(get("/interview/live/abc"))
                .andExpect(status().isNotFound())
                .andExpect(view().name("liveNotFound"));
    }

    @Test
    void voiceRoomExposesQuestionIdsButNotQuestions() throws Exception {
        InterviewSession session = session("abc", "owner");
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);
        when(promptBuilder.kickoffNote(any())).thenReturn("[HỆ THỐNG] KICKOFF");

        mockMvc.perform(get("/interview/live/abc/room"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-voice-start-button")))
                .andExpect(content().string(containsString("data-question-ids=\"q1\"")))
                .andExpect(content().string(containsString("KICKOFF")))
                .andExpect(content().string(containsString("/js/live-voice.js")))
                .andExpect(header().string("Content-Security-Policy", containsString("wss://generativelanguage.googleapis.com")))
                .andExpect(content().string(not(containsString("SECRET-QUESTION-TEXT"))));
    }

    @Test
    void textRoomUsesTheChatScript() throws Exception {
        InterviewSession session = session("abc", "owner");
        session.getConfig().setMode(InterviewMode.TEXT);
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);

        mockMvc.perform(get("/interview/live/abc/room"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-chat-form")))
                .andExpect(content().string(containsString("/js/live-text.js")))
                .andExpect(content().string(not(containsString("/js/live-voice.js"))))
                .andExpect(header().string("Content-Security-Policy", not(containsString("generativelanguage"))))
                .andExpect(content().string(not(containsString("SECRET-QUESTION-TEXT"))));
    }

    @Test
    void candidateWithoutMicrophoneCanContinueByText() throws Exception {
        InterviewSession session = session("abc", "owner");
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);

        mockMvc.perform(post("/interview/live/abc/use-text").with(csrf()))
                .andExpect(redirectedUrl("/interview/live/abc/room"));

        verify(sessionService).switchToText(session);
    }

    @Test
    void roomShowsTheAccountPictureOrInitialOfTheCandidate() throws Exception {
        UserAccount account = new UserAccount();
        account.setId(1L);
        account.setEmail("an@example.com");
        account.setDisplayName("an Nguyễn");
        account.setPasswordHash("x");
        account.setEmailVerified(true);
        when(accountService.find(1L)).thenReturn(Optional.of(account));
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session("abc", "owner"));

        mockMvc.perform(get("/interview/live/abc/room").with(user(new LocalAccountPrincipal(account))))
                .andExpect(content().string(containsString("<span>A</span>")))
                .andExpect(content().string(not(containsString("<img"))));

        account.setAvatarUrl("https://lh3.googleusercontent.com/a/photo=s96-c");

        mockMvc.perform(get("/interview/live/abc/room").with(user(new LocalAccountPrincipal(account))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("src=\"https://lh3.googleusercontent.com/a/photo=s384-c\"")));
    }

    @Test
    void endedRoomRedirectsToReport() throws Exception {
        InterviewSession session = session("abc", "owner");
        session.setStatus(InterviewStatus.COMPLETED);
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);

        mockMvc.perform(get("/interview/live/abc/room"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/interview/live/abc/report"));
    }

    @Test
    void reportOfRunningInterviewRedirectsToRoom() throws Exception {
        InterviewSession session = session("abc", "owner");
        session.setStatus(InterviewStatus.IN_PROGRESS);
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);

        mockMvc.perform(get("/interview/live/abc/report"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/interview/live/abc/room"));
    }

    private InterviewSession endedSession() {
        InterviewSession session = session("abc", "owner");
        session.setStatus(InterviewStatus.COMPLETED);
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);
        when(sessionService.state(session)).thenReturn(LiveRoomState.builder()
                .turns(List.of())
                .progress(new InterviewProgress(1, 1, "q1"))
                .build());
        return session;
    }

    private InterviewMetrics metrics() {
        return InterviewMetrics.builder().durationSeconds(125).candidateTurns(4)
                .candidateWords(200).averageAnswerWords(50).speakingSharePercent(60).build();
    }

    @Test
    void reportShowsScoreVerdictAndQuestions() throws Exception {
        InterviewSession session = endedSession();
        InterviewReport report = InterviewReport.builder()
                .overallScore(78)
                .verdict(Verdict.HIRE)
                .summary("Bạn thể hiện tốt kiến thức Spring Boot.")
                .competencies(List.of(new CompetencyScore("Giao tiếp", 7, "Mạch lạc")))
                .questions(List.of(QuestionAssessment.builder()
                        .questionId("q1").question("SECRET-QUESTION-TEXT").answerSummary("Kể về ShopX")
                        .score(8).feedback("Tốt").missedPoints(List.of("Số liệu")).sampleAnswer("Mẫu")
                        .build()))
                .strengths(List.of("Tự tin"))
                .improvements(List.of("Thêm số liệu"))
                .unansweredQuestionIds(List.of())
                .build();
        when(reportService.getOrCreateReport(session)).thenReturn(new LiveReportView(report, metrics(), false));

        mockMvc.perform(get("/interview/live/abc/report"))
                .andExpect(status().isOk())
                .andExpect(view().name("liveReport"))
                .andExpect(content().string(containsString("78")))
                .andExpect(content().string(containsString("Nên tuyển")))
                .andExpect(content().string(containsString("verdict-hire")))
                .andExpect(content().string(containsString("value=\"INTERVIEW_REPORT\"")))
                .andExpect(content().string(containsString("2:05")))
                .andExpect(content().string(containsString("Tải PDF")))
                .andExpect(content().string(containsString("/interview/live/setup?from=abc")));
    }

    @Test
    void reportWithTooLittleDataShowsMessage() throws Exception {
        InterviewSession session = endedSession();
        when(reportService.getOrCreateReport(session)).thenReturn(new LiveReportView(null, metrics(), true));

        mockMvc.perform(get("/interview/live/abc/report"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Chưa đủ dữ liệu để đánh giá")))
                .andExpect(content().string(not(containsString("INTERVIEW_REPORT"))))
                .andExpect(content().string(not(containsString("Tải PDF"))));
    }

    @Test
    void reportFailureShowsErrorWithMetrics() throws Exception {
        InterviewSession session = endedSession();
        when(reportService.getOrCreateReport(session))
                .thenThrow(new IllegalStateException("Dịch vụ AI tạm thời không phản hồi. Vui lòng thử lại sau."));
        when(metricsCalculator.calculate(session)).thenReturn(metrics());

        mockMvc.perform(get("/interview/live/abc/report"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("error", containsString("không phản hồi")))
                .andExpect(content().string(containsString("Thử lại")));
    }

    @Test
    void setupFromPreviousInterviewPrefillsForm() throws Exception {
        InterviewSession session = session("abc", "owner");
        session.setCvText("CV-PREFILL-TEXT");
        session.setJdText("JD-PREFILL-TEXT");
        session.getConfig().setQuestionCount(7);
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);

        mockMvc.perform(get("/interview/live/setup").param("from", "abc"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("form", org.hamcrest.Matchers.hasProperty("questionCount",
                        org.hamcrest.Matchers.is(7))))
                .andExpect(content().string(containsString("CV-PREFILL-TEXT")))
                .andExpect(content().string(containsString("JD-PREFILL-TEXT")));
    }

    @Test
    void setupFromUnknownInterviewFallsBackToDefaults() throws Exception {
        when(sessionService.getOwned(eq("zzz"), any())).thenThrow(new InterviewNotFoundException());

        mockMvc.perform(get("/interview/live/setup").param("from", "zzz"))
                .andExpect(status().isOk())
                .andExpect(view().name("liveSetup"))
                .andExpect(model().attribute("form", org.hamcrest.Matchers.hasProperty("questionCount",
                        org.hamcrest.Matchers.is(5))));
    }

    @Test
    void formWithoutCsrfTokenIsRejected() throws Exception {
        mockMvc.perform(multipart("/interview/live/setup").param("cvText", "CV"))
                .andExpect(status().isForbidden());

        verify(setupService, never()).create(any(), any());
    }
}
