package resumate.source;

import resumate.source.Service.AccountMailService;
import resumate.source.Repository.AccountTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import resumate.source.DTO.CreateInterviewSessionRequest;
import resumate.source.DTO.EvaluationResponse;
import resumate.source.Model.InterviewPlan;
import resumate.source.Model.InterviewReport;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewStatus;
import resumate.source.Model.PlannedQuestion;
import resumate.source.Model.TranscriptTurn;
import resumate.source.Model.TurnRole;
import resumate.source.Model.UserAccount;
import resumate.source.Model.Verdict;
import resumate.source.Repository.CvEvaluationRecordRepository;
import resumate.source.Repository.InterviewRecordRepository;
import resumate.source.Repository.InterviewSessionRepository;
import resumate.source.Repository.UserAccountRepository;
import resumate.source.Service.CloudinaryStorage;
import resumate.source.Service.EvaluateService;
import resumate.source.Service.InterviewConfigMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Đăng ký, đăng nhập và lịch sử, chạy với cơ sở dữ liệu H2 trong bộ nhớ.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AccountAndHistoryTest {

    private static final String PASSWORD = "test-password";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserAccountRepository users;
    @Autowired
    private InterviewRecordRepository interviewRecords;
    @Autowired
    private CvEvaluationRecordRepository evaluationRecords;
    @Autowired
    private InterviewSessionRepository sessions;
    @Autowired
    private AccountTokenRepository tokens;
    @MockitoBean
    private AccountMailService mailService;
    @MockitoBean
    private CloudinaryStorage storage;
    @MockitoBean
    private EvaluateService evaluateService;

    @BeforeEach
    void clearData() {
        interviewRecords.deleteAll();
        evaluationRecords.deleteAll();
        tokens.deleteAll();
        users.deleteAll();
        sessions.findAll().forEach(session -> sessions.deleteById(session.getId()));
    }

    private void register(String email) throws Exception {
        mockMvc.perform(post("/register").with(csrf())
                        .param("displayName", "An").param("email", email)
                        .param("password", PASSWORD).param("confirmPassword", PASSWORD))
                .andExpect(redirectedUrl("/check-email"));

        // Luồng xác nhận email được kiểm tra riêng trong AccountEmailTest.
        UserAccount account = users.findByEmail(email.trim().toLowerCase()).orElseThrow();
        account.setEmailVerified(true);
        users.save(account);
    }

    private MockHttpSession login(String email, MockHttpSession httpSession) throws Exception {
        mockMvc.perform(post("/login").with(csrf()).session(httpSession)
                        .param("email", email).param("password", PASSWORD))
                .andExpect(redirectedUrl("/"));
        return httpSession;
    }

    @Test
    void loginAlwaysOpensTheHomePageEvenAfterAProtectedPage() throws Exception {
        newUser("ve-trang-chu@example.com");
        MockHttpSession browser = new MockHttpSession();
        mockMvc.perform(get("/profile/history").session(browser)).andExpect(status().is3xxRedirection());

        login("ve-trang-chu@example.com", browser);
    }

    private MockHttpSession newUser(String email) throws Exception {
        register(email);
        return login(email, new MockHttpSession());
    }

    /** Buổi phỏng vấn đã có báo cáo, làm lúc chưa đăng nhập. */
    private InterviewSession guestInterview(MockHttpSession httpSession) {
        Instant start = Instant.now().minusSeconds(200);
        InterviewSession session = InterviewSession.builder()
                .id(UUID.randomUUID().toString())
                .ownerSessionId(httpSession.getId())
                .cvText("CV").jdText("JD")
                .config(new InterviewConfigMapper().toConfig(CreateInterviewSessionRequest.withDefaults()))
                .plan(InterviewPlan.builder().position("Kỹ sư Backend").candidateSummary("").questions(List.of(
                        PlannedQuestion.builder().id("q1").question("Câu 1?").build())).build())
                .transcript(new ArrayList<>(List.of(new TranscriptTurn(TurnRole.CANDIDATE, "Lời thoại cũ", start))))
                .report(InterviewReport.builder().overallScore(81).verdict(Verdict.HIRE).summary("Tóm tắt cũ")
                        .competencies(List.of()).questions(List.of()).strengths(List.of()).improvements(List.of())
                        .unansweredQuestionIds(List.of()).build())
                .status(InterviewStatus.REPORT_READY)
                .createdAt(start).startedAt(start).endedAt(start.plusSeconds(100))
                .build();
        return sessions.save(session);
    }

    @Test
    void passwordIsHashedAndEmailIsNormalized() throws Exception {
        register("  An@Example.com ");

        UserAccount account = users.findByEmail("an@example.com").orElseThrow();
        assertThat(account.getPasswordHash()).startsWith("{bcrypt}").doesNotContain(PASSWORD);

        login("AN@example.com", new MockHttpSession());
    }

    @Test
    void invalidOrDuplicateRegistrationIsRejected() throws Exception {
        register("an@example.com");

        mockMvc.perform(post("/register").with(csrf()).param("displayName", "B").param("email", "AN@example.com")
                        .param("password", PASSWORD).param("confirmPassword", PASSWORD))
                .andExpect(model().attribute("error", "Email này đã được đăng ký"));
        mockMvc.perform(post("/register").with(csrf()).param("displayName", "B").param("email", "b@example.com")
                        .param("password", PASSWORD).param("confirmPassword", "khac-mat-khau"))
                .andExpect(model().attribute("error", "Mật khẩu nhập lại không khớp"))
                .andExpect(content().string(not(containsString(PASSWORD))));
        mockMvc.perform(post("/register").with(csrf()).param("displayName", "B").param("email", "b@example.com")
                        .param("password", "ngan").param("confirmPassword", "ngan"))
                .andExpect(model().attribute("error", containsString("ít nhất 8 ký tự")));

        assertThat(users.count()).isEqualTo(1);
    }

    @Test
    void wrongPasswordAndGoogleOnlyAccountCannotUseTheForm() throws Exception {
        register("an@example.com");
        UserAccount google = new UserAccount();
        google.setEmail("g@example.com");
        google.setDisplayName("G");
        google.setGoogleSubject("sub-1");
        google.setCreatedAt(Instant.now());
        users.save(google);

        for (String email : List.of("an@example.com", "g@example.com", "none@example.com")) {
            mockMvc.perform(post("/login").with(csrf()).param("email", email).param("password", "sai-mat-khau"))
                    .andExpect(redirectedUrl("/login?error"));
        }
    }

    @Test
    void historyRequiresLoginButToolsStayOpenToGuests() throws Exception {
        mockMvc.perform(get("/profile/history")).andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/cv-evaluation")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Đăng nhập")));
        mockMvc.perform(get("/interview/live/setup")).andExpect(status().isOk());
    }

    @Test
    void cvEvaluationIsSavedOnlyForLoggedInUsersAndIsPrivate() throws Exception {
        when(evaluateService.evaluate(any())).thenReturn(EvaluationResponse.builder().evaluationScore(64)
                .summary("Khá khớp").strengths(List.of()).weaknesses(List.of()).improvements(List.of("Thêm số liệu")).build());

        mockMvc.perform(multipart("/cv-evaluation").with(csrf()).param("cvText", "CV").param("jdText", "JD"))
                .andExpect(status().isOk());
        assertThat(evaluationRecords.count()).isZero();

        MockHttpSession an = newUser("an@example.com");
        mockMvc.perform(multipart("/cv-evaluation").with(csrf()).session(an)
                        .param("cvText", "Nguyễn Văn An 0900").param("jdText", "Tuyển Java Developer\nYêu cầu..."))
                .andExpect(status().isOk());

        String id = evaluationRecords.findAll().getFirst().getId();
        mockMvc.perform(get("/profile/history").session(an))
                .andExpect(content().string(containsString("Tuyển Java Developer")))
                .andExpect(content().string(containsString("64/100")))
                .andExpect(content().string(not(containsString("0900"))));
        mockMvc.perform(get("/profile/history/cv/" + id).session(an))
                .andExpect(content().string(containsString("Thêm số liệu")));

        // Người khác không xem và không xóa được.
        MockHttpSession binh = newUser("binh@example.com");
        mockMvc.perform(get("/profile/history/cv/" + id).session(binh)).andExpect(redirectedUrl("/profile/history"));
        mockMvc.perform(post("/profile/history/cv/" + id + "/delete").with(csrf()).session(binh));
        assertThat(evaluationRecords.count()).isEqualTo(1);

        mockMvc.perform(post("/profile/history/cv/" + id + "/delete").with(csrf()).session(an));
        assertThat(evaluationRecords.count()).isZero();
    }

    @Test
    void guestInterviewIsKeptAfterLoginAndSurvivesMemoryCleanup() throws Exception {
        register("an@example.com");
        MockHttpSession browser = new MockHttpSession();
        InterviewSession interview = guestInterview(browser);
        String report = "/interview/live/" + interview.getId() + "/report";

        login("an@example.com", browser);
        mockMvc.perform(get("/profile/history").session(browser))
                .andExpect(content().string(containsString("Kỹ sư Backend")))
                .andExpect(content().string(containsString("81/100")));

        // Mất khỏi bộ nhớ (dọn định kỳ hoặc khởi động lại) vẫn mở lại được đầy đủ.
        sessions.deleteById(interview.getId());
        mockMvc.perform(get(report).session(browser)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Tóm tắt cũ")))
                .andExpect(content().string(containsString("Lời thoại cũ")));

        // Khách và tài khoản khác không xem được.
        mockMvc.perform(get(report)).andExpect(status().isNotFound());
        MockHttpSession binh = newUser("binh@example.com");
        mockMvc.perform(get(report).session(binh)).andExpect(status().isNotFound());
        mockMvc.perform(post("/profile/history/interviews/" + interview.getId() + "/delete").with(csrf()).session(binh));
        assertThat(interviewRecords.count()).isEqualTo(1);

        mockMvc.perform(post("/profile/history/interviews/" + interview.getId() + "/delete").with(csrf()).session(browser));
        assertThat(interviewRecords.count()).isZero();
        mockMvc.perform(get(report).session(browser)).andExpect(status().isNotFound());
    }

    @Test
    void savedCvCanBePreviewedOnlyByItsOwner() throws Exception {
        MockHttpSession an = newUser("an@example.com");
        UserAccount account = users.findByEmail("an@example.com").orElseThrow();
        account.setCvPublicId("cv-1");
        account.setCvFileName("CV An.PDF");
        users.save(account);
        byte[] pdf = "%PDF-1.4".getBytes();
        when(storage.downloadCv("cv-1")).thenReturn(pdf);

        mockMvc.perform(get("/profile/cv/preview").session(an))
                .andExpect(content().contentType("application/pdf"))
                .andExpect(content().bytes(pdf))
                .andExpect(header().string("Content-Disposition", containsString("inline")))
                .andExpect(header().string("X-Frame-Options", "SAMEORIGIN"));

        mockMvc.perform(get("/profile/cv/preview")).andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/profile/cv/preview").session(newUser("binh@example.com")))
                .andExpect(content().string(containsString("Bạn chưa lưu CV mặc định")));
    }
}
