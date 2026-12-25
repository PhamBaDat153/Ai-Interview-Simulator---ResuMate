package resumate.source;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import resumate.source.DTO.CreateInterviewSessionRequest;
import resumate.source.DTO.GeminiMessage;
import resumate.source.Model.CoachingNote;
import resumate.source.Model.CoachingNotebook;
import resumate.source.Model.InterviewPlan;
import resumate.source.Model.InterviewReport;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewStatus;
import resumate.source.Model.InterviewStyle;
import resumate.source.Model.PlannedQuestion;
import resumate.source.Model.PracticePoint;
import resumate.source.Model.RoleName;
import resumate.source.Model.SavedAnswer;
import resumate.source.Model.TranscriptTurn;
import resumate.source.Model.TurnRole;
import resumate.source.Model.UserAccount;
import resumate.source.Model.Verdict;
import resumate.source.Repository.AccountTokenRepository;
import resumate.source.Repository.InterviewRecordRepository;
import resumate.source.Repository.InterviewSessionRepository;
import resumate.source.Repository.PracticePointRepository;
import resumate.source.Repository.PracticeSettingsRepository;
import resumate.source.Repository.RoleRepository;
import resumate.source.Repository.SavedAnswerRepository;
import resumate.source.Repository.UserAccountRepository;
import resumate.source.Service.AccountMailService;
import resumate.source.Service.CloudinaryStorage;
import resumate.source.Service.InterviewConfigMapper;
import resumate.source.Service.InterviewPromptBuilder;
import resumate.source.Service.PracticeService;
import resumate.source.Service.llm.LlmProvider;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Hồ sơ luyện tập: thiết lập mặc định, điểm cần luyện, câu trả lời đã lưu, và việc dùng chúng trong buổi tập.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PracticeProfileTest {

    private static final String PASSWORD = "test-password";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserAccountRepository users;
    @Autowired
    private RoleRepository roles;
    @Autowired
    private AccountTokenRepository tokens;
    @Autowired
    private InterviewRecordRepository interviews;
    @Autowired
    private InterviewSessionRepository sessions;
    @Autowired
    private PracticeSettingsRepository settings;
    @Autowired
    private PracticePointRepository points;
    @Autowired
    private SavedAnswerRepository answers;
    @Autowired
    private PracticeService practice;
    @Autowired
    private InterviewPromptBuilder prompts;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @MockitoBean
    private AccountMailService mailService;
    @MockitoBean
    private CloudinaryStorage storage;
    @MockitoBean
    private LlmProvider llm;

    @BeforeEach
    @AfterEach
    void clearData() {
        settings.deleteAll();
        points.deleteAll();
        answers.deleteAll();
        interviews.deleteAll();
        tokens.deleteAll();
        users.deleteAll();
        sessions.findAll().forEach(session -> sessions.deleteById(session.getId()));
        when(llm.supportsCoaching()).thenReturn(true);
    }

    // ===================== Hỗ trợ =====================

    private MockHttpSession user(String email) throws Exception {
        UserAccount account = new UserAccount();
        account.setEmail(email);
        account.setDisplayName("An");
        account.setPasswordHash(passwordEncoder.encode(PASSWORD));
        account.setEmailVerified(true);
        account.setCreatedAt(Instant.now());
        account.getRoles().add(roles.findByName(RoleName.USER).orElseThrow());
        users.save(account);

        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(post("/login").with(csrf()).session(session).param("email", email).param("password", PASSWORD))
                .andExpect(redirectedUrl("/profile"));
        return session;
    }

    private Long id(String email) {
        return users.findByEmail(email).orElseThrow().getId();
    }

    private ResultActions send(MockHttpSession session, String url, String... params) throws Exception {
        MockHttpServletRequestBuilder request = post(url).with(csrf()).session(session);
        for (int index = 0; index < params.length; index += 2) {
            request.param(params[index], params[index + 1]);
        }
        return mockMvc.perform(request);
    }

    private ResultActions open(MockHttpSession session, String url) throws Exception {
        return mockMvc.perform(get(url).session(session));
    }

    private ResultActions saveSettings(MockHttpSession session, String voice) throws Exception {
        return send(session, "/profile/practice/settings", "style", "COACHING", "mode", "TEXT", "level", "SENIOR",
                "interviewType", "TECHNICAL", "difficulty", "HARD", "language", "EN", "persona", "STRICT",
                "voiceName", voice);
    }

    private InterviewSession finished(Long ownerId, InterviewStyle style) {
        CreateInterviewSessionRequest form = CreateInterviewSessionRequest.withDefaults();
        form.setStyle(style);
        Instant start = Instant.now().minusSeconds(200);
        InterviewSession session = InterviewSession.builder()
                .id(UUID.randomUUID().toString())
                .ownerUserId(ownerId)
                .cvText("CV").jdText("JD")
                .config(new InterviewConfigMapper().toConfig(form))
                .plan(InterviewPlan.builder().position("Kỹ sư Backend").candidateSummary("").questions(List.of(
                        PlannedQuestion.builder().id("q1").question("Câu 1?").build(),
                        PlannedQuestion.builder().id("q2").question("Câu 2?").build())).build())
                .transcript(new ArrayList<>(List.of(new TranscriptTurn(TurnRole.CANDIDATE, "Trả lời", start))))
                .status(InterviewStatus.REPORT_READY)
                .createdAt(start).startedAt(start).endedAt(start.plusSeconds(100))
                .build();

        if (style == InterviewStyle.COACHING) {
            session.setCoachingNotebook(CoachingNotebook.builder().nextSteps(List.of("Nêu số liệu", "Nói ngắn hơn")).notes(List.of(
                    CoachingNote.builder().questionId("q1").question("Câu 1?").firstAnswer("Em sửa lỗi")
                            .improvedAnswer("Tôi giảm từ [số] xuống [số].").outline(List.of("Bối cảnh", "Kết quả"))
                            .takeaway("Có số liệu").build(),
                    CoachingNote.builder().questionId("q2").question("Câu 2?").firstAnswer("").improvedAnswer("")
                            .outline(List.of()).takeaway("").build())).build());
        } else {
            session.setReport(InterviewReport.builder().overallScore(60).verdict(Verdict.HIRE).summary("Tóm tắt")
                    .competencies(List.of()).questions(List.of()).strengths(List.of())
                    .improvements(List.of("Giải thích lựa chọn index")).unansweredQuestionIds(List.of()).build());
        }
        return sessions.save(session);
    }

    // ===================== Thiết lập mặc định =====================

    @Test
    void savedSettingsAndDesiredPositionPrefillTheSetupForm() throws Exception {
        MockHttpSession person = user("an@example.com");
        UserAccount account = users.findByEmail("an@example.com").orElseThrow();
        account.setDesiredPosition("Kỹ sư Backend");
        users.save(account);

        open(person, "/profile/practice").andExpect(status().isOk()).andExpect(content().string(containsString("Thiết lập mặc định")));
        saveSettings(person, "Kore").andExpect(redirectedUrl("/profile/practice")).andExpect(flash().attributeExists("notice"));
        saveSettings(person, "Puck").andExpect(flash().attributeExists("notice"));
        assertThat(settings.count()).isEqualTo(1);

        CreateInterviewSessionRequest form = (CreateInterviewSessionRequest) open(person, "/interview/live/setup")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Lấy từ hồ sơ của bạn")))
                .andReturn().getModelAndView().getModel().get("form");
        assertThat(form).extracting("style", "mode", "level", "interviewType", "difficulty", "language", "persona")
                .extracting(Object::toString)
                .containsExactly("COACHING", "TEXT", "SENIOR", "TECHNICAL", "HARD", "EN", "STRICT");
        assertThat(form.getVoiceName()).isEqualTo("Puck");
        assertThat(form.getQuestionCount()).isEqualTo(3);
        assertThat(form.getTargetPosition()).isEqualTo("Kỹ sư Backend");

        // Mô hình không hỗ trợ luyện tập: không chọn sẵn kiểu đang bị ẩn.
        when(llm.supportsCoaching()).thenReturn(false);
        form = (CreateInterviewSessionRequest) open(person, "/interview/live/setup")
                .andReturn().getModelAndView().getModel().get("form");
        assertThat(form.getStyle()).isEqualTo(InterviewStyle.SIMULATION);
        assertThat(form.getQuestionCount()).isEqualTo(5);
    }

    @Test
    void invalidSettingsAreRejected() throws Exception {
        MockHttpSession person = user("an@example.com");
        saveSettings(person, "KhongCo").andExpect(flash().attributeExists("error"));
        send(person, "/profile/practice/settings", "level", "BOSS").andExpect(flash().attributeExists("error"));
        send(person, "/profile/practice/settings", "level", "JUNIOR").andExpect(flash().attributeExists("error"));
        assertThat(settings.count()).isZero();
    }

    // ===================== Điểm cần luyện =====================

    @Test
    void pointsCanBeAddedEditedMasteredAndDeletedOnlyByTheirOwner() throws Exception {
        MockHttpSession person = user("an@example.com");
        MockHttpSession other = user("binh@example.com");

        send(person, "/profile/practice/points", "content", "  Nêu   số liệu\n<b>x</b> ").andExpect(flash().attributeExists("notice"));
        send(person, "/profile/practice/points", "content", "nêu số liệu <B>x</B>");
        send(person, "/profile/practice/points", "content", "   ").andExpect(flash().attributeExists("error"));
        assertThat(points.findAll()).singleElement().extracting(PracticePoint::getContent).isEqualTo("Nêu số liệu <b>x</b>");
        open(person, "/profile/practice").andExpect(content().string(containsString("Nêu số liệu &lt;b&gt;x&lt;/b&gt;")));

        String url = "/profile/practice/points/" + points.findAll().getFirst().getId();
        send(other, url, "content", "Đổi").andExpect(flash().attributeExists("error"));
        send(other, url + "/status", "mastered", "true").andExpect(flash().attributeExists("error"));
        send(other, url + "/delete");
        assertThat(points.findAll()).singleElement()
                .matches(point -> !point.isMastered() && point.getContent().startsWith("Nêu số liệu"));

        send(person, url, "content", "Nói ngắn hơn");
        send(person, url + "/status", "mastered", "true");
        assertThat(practice.pointsForSession(id("an@example.com"))).isEmpty();
        open(person, "/profile/practice").andExpect(content().string(containsString("Đã ổn (1)")));

        // Thêm lại điểm đã ổn thì luyện tiếp, không tạo dòng thứ hai.
        send(person, "/profile/practice/points", "content", "nói ngắn hơn");
        assertThat(practice.pointsForSession(id("an@example.com"))).containsExactly("Nói ngắn hơn");

        send(person, url + "/delete").andExpect(flash().attributeExists("notice"));
        assertThat(points.count()).isZero();
    }

    @Test
    void newestActivePointsReachTheQuestionAndCoachPrompts() throws Exception {
        MockHttpSession person = user("an@example.com");
        for (int number = 1; number <= 6; number++) {
            send(person, "/profile/practice/points", "content", number == 6 ? "Gọi 0912345678 trước" : "Điểm số " + number);
        }
        when(llm.generateJson(anyString(), any(), any(), eq(InterviewPlan.class))).thenReturn(InterviewPlan.builder()
                .position("Dev").questions(List.of(
                        PlannedQuestion.builder().question("A?").build(),
                        PlannedQuestion.builder().question("B?").build(),
                        PlannedQuestion.builder().question("C?").build())).build());

        open(person, "/interview/live/setup").andExpect(content().string(containsString("5 điểm từ hồ sơ")));
        send(person, "/interview/live/setup", "cvText", "CV", "jdText", "JD", "style", "COACHING", "mode", "TEXT",
                "level", "JUNIOR", "interviewType", "MIXED", "difficulty", "MEDIUM", "language", "VI",
                "persona", "FRIENDLY", "questionCount", "3", "maxFollowUps", "1", "feedbackTiming", "END_ONLY")
                .andExpect(status().is3xxRedirection());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<GeminiMessage>> messages = ArgumentCaptor.forClass(List.class);
        verify(llm).generateJson(anyString(), messages.capture(), any(), eq(InterviewPlan.class));
        String planPrompt = messages.getValue().getFirst().getText();
        String coachPrompt = prompts.build(sessions.findAll().iterator().next());

        for (String prompt : List.of(planPrompt, coachPrompt)) {
            assertThat(prompt).contains("ĐIỂM ỨNG VIÊN ĐANG LUYỆN ====", "- Điểm số 2", "- Điểm số 5")
                    .doesNotContain("Điểm số 1", "0912345678");
        }
    }

    // ===================== Lưu từ sổ tay và báo cáo =====================

    @Test
    void notebookSuggestionsAndAnswersAreSavedOnceAndOutliveTheHistory() throws Exception {
        MockHttpSession person = user("an@example.com");
        InterviewSession session = finished(id("an@example.com"), InterviewStyle.COACHING);
        String url = "/interview/live/" + session.getId();

        open(person, url + "/report").andExpect(content().string(containsString("Lưu câu trả lời")));
        for (int time = 0; time < 2; time++) {
            send(person, url + "/practice-points", "index", "1").andExpect(redirectedUrl(url + "/report#luyen-tiep"));
            send(person, url + "/saved-answers", "questionId", "q1").andExpect(redirectedUrl(url + "/report#q1"));
        }
        send(person, url + "/practice-points", "index", "9").andExpect(flash().attributeExists("practiceError"));
        send(person, url + "/saved-answers", "questionId", "q2").andExpect(flash().attributeExists("practiceError"));
        send(person, url + "/saved-answers", "questionId", "//evil").andExpect(redirectedUrl(url + "/report"));

        assertThat(points.findAll()).singleElement().extracting(PracticePoint::getContent).isEqualTo("Nói ngắn hơn");
        SavedAnswer answer = answers.findAll().getFirst();
        assertThat(answers.count()).isEqualTo(1);
        assertThat(answer.getOutlineSteps()).containsExactly("Bối cảnh", "Kết quả");
        open(person, url + "/report")
                .andExpect(model().attribute("suggestionSaved", List.of(false, true)))
                .andExpect(content().string(containsString("Đã lưu.")))
                .andExpect(content().string(not(containsString("Lưu câu trả lời"))));

        send(person, "/profile/history/interviews/" + session.getId() + "/delete");
        send(person, "/profile/practice/answers/" + answer.getId(), "answer", "Tôi giảm từ 3 giây xuống 1 giây.\r\nXong.");
        open(person, "/profile/practice").andExpect(content().string(containsString("Tôi giảm từ 3 giây xuống 1 giây.\nXong.")));

        MockHttpSession other = user("binh@example.com");
        send(other, "/profile/practice/answers/" + answer.getId(), "answer", "Đổi").andExpect(flash().attributeExists("error"));
        send(other, "/profile/practice/answers/" + answer.getId() + "/delete");
        assertThat(answers.count()).isEqualTo(1);
        send(person, "/profile/practice/answers/" + answer.getId() + "/delete");
        assertThat(answers.count()).isZero();
    }

    @Test
    void reportSuggestionsCanBeSavedButNotByOthersOrGuests() throws Exception {
        MockHttpSession person = user("an@example.com");
        InterviewSession session = finished(id("an@example.com"), InterviewStyle.SIMULATION);
        String url = "/interview/live/" + session.getId();

        send(user("binh@example.com"), url + "/practice-points", "index", "0").andExpect(status().isNotFound());

        open(person, url + "/report").andExpect(content().string(containsString("Thêm vào điểm cần luyện")));
        send(person, url + "/practice-points", "index", "0");
        assertThat(practice.pointsForSession(id("an@example.com"))).containsExactly("Giải thích lựa chọn index");

        MockHttpSession guest = new MockHttpSession();
        InterviewSession guestSession = finished(null, InterviewStyle.COACHING);
        guestSession.setOwnerSessionId(guest.getId());
        String guestUrl = "/interview/live/" + guestSession.getId();
        open(guest, guestUrl + "/report").andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Lưu câu trả lời"))));
        send(guest, guestUrl + "/saved-answers", "questionId", "q1").andExpect(redirectedUrl("/login"));
        mockMvc.perform(get("/profile/practice")).andExpect(status().is3xxRedirection());
    }

    // ===================== Xóa =====================

    @Test
    void practiceDataIsRemovedOnRequestAndWithTheAccount() throws Exception {
        MockHttpSession person = user("an@example.com");

        for (String url : List.of("/profile/data/delete", "/profile/delete")) {
            saveSettings(person, "");
            send(person, "/profile/practice/points", "content", "Nêu số liệu");
            practice.saveAnswer(id("an@example.com"), finished(id("an@example.com"), InterviewStyle.COACHING), "q1");
            assertThat(settings.count() + points.count() + answers.count()).isEqualTo(3);

            send(person, url, "email", "an@example.com").andExpect(status().is3xxRedirection());
            assertThat(settings.count() + points.count() + answers.count()).isZero();
        }
        assertThat(users.count()).isZero();
    }
}
