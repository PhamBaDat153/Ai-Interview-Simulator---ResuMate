package resumate.source;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import resumate.source.DTO.AdminAlert;
import resumate.source.DTO.AiStats;
import resumate.source.DTO.BarRow;
import resumate.source.DTO.BudgetForm;
import resumate.source.DTO.InterviewFilter;
import resumate.source.DTO.InterviewStats;
import resumate.source.DTO.OverviewStats;
import resumate.source.DTO.Period;
import resumate.source.DTO.SystemSettingsForm;
import resumate.source.Model.AiCall;
import resumate.source.Model.AiOutcome;
import resumate.source.Model.AiTask;
import resumate.source.Model.AuditAction;
import resumate.source.Model.AuditLog;
import resumate.source.Model.Feedback;
import resumate.source.Model.FeedbackFeature;
import resumate.source.Model.InterviewLevel;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewStat;
import resumate.source.Model.InterviewStyle;
import resumate.source.Model.RoleName;
import resumate.source.Model.UserAccount;
import resumate.source.Repository.AiCallRepository;
import resumate.source.Repository.AppSettingRepository;
import resumate.source.Repository.AuditLogRepository;
import resumate.source.Repository.FeedbackRepository;
import resumate.source.Repository.InterviewStatRepository;
import resumate.source.Repository.RoleRepository;
import resumate.source.Repository.AccountTokenRepository;
import resumate.source.Repository.InterviewRecordRepository;
import resumate.source.Repository.CvEvaluationRecordRepository;
import resumate.source.Repository.SavedAnswerRepository;
import resumate.source.Repository.UserAccountRepository;
import resumate.source.Service.AccountMailService;
import resumate.source.Service.AdminStatsService;
import resumate.source.Service.PersonalDataService;
import resumate.source.Service.SettingsService;
import resumate.source.Service.SystemHealthService;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Số liệu, cảnh báo, cài đặt và phản hồi trên trang quản trị.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AdminReportTest {

    // 01:00 ngày 10/03/2026 ở Việt Nam, còn ở UTC vẫn là ngày 09.
    private static final Instant NOW = Instant.parse("2026-03-09T18:00:00Z");
    private static final String PASSWORD = "test-password";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private AdminStatsService stats;
    @Autowired
    private SystemHealthService health;
    @Autowired
    private SettingsService settings;
    @Autowired
    private PersonalDataService personalData;
    @Autowired
    private AiCallRepository aiCalls;
    @Autowired
    private InterviewStatRepository interviews;
    @Autowired
    private FeedbackRepository feedback;
    @Autowired
    private AppSettingRepository appSettings;
    @Autowired
    private AuditLogRepository logs;
    @Autowired
    private AccountTokenRepository accountTokenRepository;
    @Autowired
    private InterviewRecordRepository interviewRecordRepository;
    @Autowired
    private CvEvaluationRecordRepository cvEvaluationRecordRepository;
    @Autowired
    private SavedAnswerRepository savedAnswerRepository;
    @Autowired
    private UserAccountRepository users;
    @Autowired
    private RoleRepository roles;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @MockitoBean
    private AccountMailService mailService;

    @BeforeEach
    @AfterEach
    void clearData() {
        aiCalls.deleteAll();
        interviews.deleteAll();
        feedback.deleteAll();
        logs.deleteAll();
        accountTokenRepository.deleteAll();
        interviewRecordRepository.deleteAll();
        cvEvaluationRecordRepository.deleteAll();
        savedAnswerRepository.deleteAll();
        users.deleteAll();
        // Đưa mọi cài đặt về mặc định, cả bản trong bộ nhớ.
        settings.saveSystem(new SystemSettingsForm(30, 20, true, true, ""));
        settings.saveBudget(new BudgetForm(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 5));
        appSettings.deleteAll();
    }

    private void call(Instant time, AiTask task, String model, AiOutcome outcome, int ms, Integer input, Integer output) {
        AiCall call = new AiCall();
        call.setCreatedAt(time);
        call.setTask(task);
        call.setModel(model);
        call.setOutcome(outcome);
        call.setDurationMs(ms);
        call.setInputTokens(input);
        call.setOutputTokens(output);
        aiCalls.save(call);
    }

    private InterviewStat interview(Instant time, InterviewStyle style, int reached, int answers, boolean result) {
        InterviewStat stat = new InterviewStat();
        stat.setCreatedAt(time);
        stat.setStyle(style);
        stat.setMode(InterviewMode.VOICE);
        stat.setLevel(InterviewLevel.values()[0]);
        stat.setQuestionCount(3);
        stat.setReachedQuestion(reached);
        stat.setAnswerCount(answers);
        stat.setDurationSeconds(600);
        stat.setEnteredAt(time);
        stat.setEndedAt(time.plusSeconds(600));
        stat.setResultAt(result ? time.plusSeconds(660) : null);
        return interviews.save(stat);
    }

    private MockHttpSession admin() throws Exception {
        return login("admin@example.com", RoleName.USER, RoleName.ADMIN);
    }

    private MockHttpSession login(String email, RoleName... names) throws Exception {
        UserAccount account = new UserAccount();
        account.setEmail(email);
        account.setDisplayName("An");
        account.setPasswordHash(passwordEncoder.encode(PASSWORD));
        account.setEmailVerified(true);
        account.setCreatedAt(Instant.now());
        for (RoleName name : names) {
            account.getRoles().add(roles.findByName(name).orElseThrow());
        }
        users.save(account);
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(post("/login").with(csrf()).session(session).param("email", email).param("password", PASSWORD))
                .andExpect(redirectedUrl("/profile"));
        return session;
    }

    private AuditLog lastLog() {
        return logs.findTop10ByOrderByCreatedAtDescIdDesc().getFirst();
    }

    // ===================== Số liệu =====================

    @Test
    void overviewCountsByVietnameseDayAndComparesWithThePreviousPeriod() {
        interview(Instant.parse("2026-03-09T17:30:00Z"), InterviewStyle.SIMULATION, 3, 4, true);  // 00:30 ngày 10
        interview(Instant.parse("2026-03-09T16:30:00Z"), InterviewStyle.COACHING, 2, 2, false);   // 23:30 ngày 09
        interview(Instant.parse("2026-03-02T10:00:00Z"), InterviewStyle.SIMULATION, 1, 1, false); // kỳ trước
        call(Instant.parse("2026-03-03T17:00:00Z"), AiTask.CV_EVALUATION, "gemini", AiOutcome.SUCCESS, 1000, 1, 1); // 00:00 ngày 04
        call(Instant.parse("2026-03-09T17:10:00Z"), AiTask.CV_EVALUATION, "gemini", AiOutcome.SERVICE_ERROR, 1000, null, null);

        OverviewStats result = stats.overview(new Period(7, NOW));

        assertThat(result.usage().columns()).hasSize(7);
        assertThat(result.usage().columns().get(0).title()).isEqualTo("04/03/2026");
        assertThat(result.usage().columns().get(0).values()).containsExactly("0", "0", "1");
        assertThat(result.usage().columns().get(5).values()).containsExactly("0", "1", "0");
        assertThat(result.usage().columns().get(6).values()).containsExactly("1", "0", "0");
        assertThat(result.kpis().get(1).value()).isEqualTo("2");
        assertThat(result.kpis().get(1).note()).isEqualTo("tăng 1 so với kỳ trước");
        // Ít số liệu thì hiện số đếm, không hiện phần trăm.
        assertThat(result.kpis().get(2).value()).isEqualTo("1/2");
        assertThat(result.kpis().get(3).value()).isEqualTo("1/2");
        assertThat(result.funnel()).extracting(BarRow::value).containsExactly("2", "2", "2", "1", "1");
    }

    @Test
    void longPeriodIsGroupedByWeek() {
        Period period = new Period(91, NOW);
        assertThat(period.slots()).hasSize(13);
        assertThat(period.slotOf(period.from())).isZero();
        assertThat(period.slotOf(NOW)).isEqualTo(12);
        assertThat(Period.of(5).days()).isEqualTo(14);
    }

    @Test
    void aiPageMeasuresWaitingErrorsAndCost() {
        settings.saveBudget(new BudgetForm(new BigDecimal("10"), new BigDecimal("1"), new BigDecimal("2"), new BigDecimal("0.1"), 5));
        Instant today = Instant.parse("2026-03-09T17:10:00Z");
        call(today, AiTask.INTERVIEW_PLAN, "gemini", AiOutcome.SUCCESS, 2000, 1_000_000, 500_000);
        call(today, AiTask.INTERVIEW_PLAN, "gemini", AiOutcome.SUCCESS, 4000, 0, 0);
        call(today, AiTask.INTERVIEW_REPORT, "gemini", AiOutcome.SUCCESS, 9000, 0, 500_000);
        call(today, AiTask.CV_EVALUATION, AiCall.LOCAL_MODEL, AiOutcome.SUCCESS, 3000, 5_000_000, 5_000_000);
        call(today, AiTask.CV_EVALUATION, "gemini", AiOutcome.RATE_LIMITED, 50, null, null);
        interview(today, InterviewStyle.SIMULATION, 3, 4, true); // 10 phút giọng nói

        AiStats result = stats.ai(new Period(7, NOW));

        // 1 + 1 (soạn câu hỏi) + 1 (báo cáo) + 1 (giọng nói); mô hình local không mất tiền.
        assertThat(result.kpis().get(4).value()).isEqualTo("4 USD");
        assertThat(result.tasks()).extracting(BarRow::label)
                .containsExactly("Soạn câu hỏi", "Báo cáo phỏng vấn", "Giọng nói", "Đánh giá CV");
        assertThat(result.failures()).extracting(BarRow::label).containsExactly("Vượt hạn mức của nhà cung cấp");
        assertThat(result.errors().points().getLast().values()).containsExactly("20%");
        assertThat(result.errors().points().getFirst().values()).containsExactly("");
        assertThat(result.waiting().points().getLast().values()).containsExactly("3 giây", "9 giây");
        assertThat(stats.budget(NOW).percent()).isEqualTo(40);
    }

    @Test
    void interviewPageShowsWherePeopleStop() {
        interview(NOW.minusSeconds(60), InterviewStyle.SIMULATION, 3, 4, true);
        interview(NOW.minusSeconds(60), InterviewStyle.SIMULATION, 2, 1, false);
        interview(NOW.minusSeconds(60), InterviewStyle.SIMULATION, 1, 0, false);
        interview(NOW.minusSeconds(60), InterviewStyle.COACHING, 2, 5, false);

        InterviewStats result = stats.interviews(new Period(7, NOW), new InterviewFilter(InterviewStyle.SIMULATION, null, null));

        assertThat(result.kpis().getFirst().value()).isEqualTo("3");
        assertThat(result.stops().columns()).extracting(column -> column.values().getFirst()).containsExactly("1", "0", "1");
        // 00:59 thứ ba ở Việt Nam.
        assertThat(result.hours().get(1).cells().getFirst().count()).isEqualTo(3);
        assertThat(result.hours().get(1).cells().getFirst().level()).isEqualTo(4);
    }

    // ===================== Trang =====================

    @Test
    void onlyAdminsOpenTheNewPagesWithAndWithoutData() throws Exception {
        MockHttpSession admin = admin();
        MockHttpSession user = login("an@example.com", RoleName.USER);
        List<String> pages = List.of("/admin", "/admin/ai", "/admin/interviews", "/admin/feedback", "/admin/system", "/admin/users");

        for (String page : pages) {
            mockMvc.perform(get(page).session(user)).andExpect(status().isForbidden());
            mockMvc.perform(get(page).session(admin)).andExpect(status().isOk());
        }
        mockMvc.perform(post("/admin/system/settings").with(csrf()).session(user)).andExpect(status().isForbidden());

        Instant now = Instant.now().minusSeconds(5);
        interview(now, InterviewStyle.COACHING, 2, 2, false);
        call(now, AiTask.COACHING_TURN, "gemini", AiOutcome.SUCCESS, 1500, 100, 20);

        for (String page : pages) {
            mockMvc.perform(get(page).param("days", "91").session(admin)).andExpect(status().isOk());
        }
        mockMvc.perform(get("/admin/ai").session(admin)).andExpect(content().string(containsString("Luyện tập nhắn tin")));
    }

    // ===================== Cài đặt =====================

    @Test
    void settingsApplyAtOnceAndTheLogKeepsOldAndNewValues() throws Exception {
        MockHttpSession admin = admin();

        mockMvc.perform(post("/admin/system/settings").with(csrf()).session(admin)
                        .param("aiAccountLimit", "30").param("aiGuestLimit", "0")
                        .param("coachingEnabled", "true").param("siteNotice", "Tối nay <b>nâng cấp</b>"))
                .andExpect(flash().attributeExists("notice"));

        assertThat(lastLog().getAction()).isEqualTo(AuditAction.ADMIN_SAVE_SETTINGS);
        assertThat(lastLog().getDetail()).isEqualTo("Lượt AI mỗi khách: 20 thành 0; Phỏng vấn bằng giọng nói: bật thành tắt; "
                + "Thông báo trên trang: trống thành Tối nay <b>nâng cấp</b>");
        mockMvc.perform(get("/")).andExpect(content().string(containsString("Tối nay &lt;b&gt;nâng cấp&lt;/b&gt;")));
        mockMvc.perform(get("/interview/live/setup")).andExpect(content().string(containsString("Đang tạm đóng")));
        mockMvc.perform(post("/interview/live/setup").with(csrf()).session(admin).param("style", "SIMULATION").param("mode", "VOICE")
                        .param("level", "JUNIOR").param("interviewType", "MIXED").param("persona", "FRIENDLY").param("feedbackTiming", "END_ONLY")
                        .param("language", "VI").param("maxFollowUps", "1").param("difficulty", "MEDIUM")
                        .param("questionCount", "5").param("cvText", "CV").param("jdText", "JD"))
                .andExpect(content().string(containsString("đang tạm đóng")));
        mockMvc.perform(post("/cv-evaluation").with(csrf()).param("cvText", "CV").param("jdText", "JD"))
                .andExpect(content().string(containsString("Hãy đăng nhập")));
    }

    @Test
    void invalidSettingsAreRejected() throws Exception {
        MockHttpSession admin = admin();

        for (String limit : List.of("-1", "1001", "abc", "")) {
            mockMvc.perform(post("/admin/system/settings").with(csrf()).session(admin)
                            .param("aiAccountLimit", limit).param("aiGuestLimit", "20"))
                    .andExpect(flash().attributeExists("error"));
        }
        mockMvc.perform(post("/admin/ai/budget").with(csrf()).session(admin).param("monthlyBudget", "-5").param("inputPrice", "0")
                        .param("outputPrice", "0").param("voiceMinutePrice", "0").param("errorAlertPercent", "5"))
                .andExpect(flash().attributeExists("error"));

        assertThat(settings.aiAccountLimit()).isEqualTo(30);
        assertThat(settings.isVoiceEnabled()).isTrue();
    }

    // ===================== Cảnh báo =====================

    @Test
    void alertsAppearOnlyAboveTheirThresholds() {
        Instant now = Instant.now().minusSeconds(5);
        settings.saveBudget(new BudgetForm(new BigDecimal("1"), new BigDecimal("1"), BigDecimal.ZERO, BigDecimal.ZERO, 5));
        for (int i = 0; i < 19; i++) {
            call(now, AiTask.INTERVIEW_TURN, "gemini", i == 0 ? AiOutcome.UNREACHABLE : AiOutcome.SUCCESS, 1000, 0, 0);
        }
        for (int i = 0; i < 20; i++) {
            failedLogin(now, "2001:db8::" + (i + 1));
        }
        assertThat(alertTexts()).noneMatch(text -> text.contains("AI lỗi") || text.contains("đăng nhập") || text.contains("ngân sách"));

        failedLogin(now, "2001:db8::99");
        // Lần gọi thứ 20: 1/20 lỗi vừa đúng ngưỡng 5%. Đầu tháng thì năm giây trước có thể thuộc tháng trước.
        call(Instant.now().minusMillis(1), AiTask.INTERVIEW_TURN, "gemini", AiOutcome.SUCCESS, 1000, 850_000, 0);

        assertThat(alertTexts()).anyMatch(text -> text.startsWith("AI lỗi 5%"))
                .anyMatch(text -> text.startsWith("21 lần đăng nhập"))
                .anyMatch(text -> text.contains("85% ngân sách"));
    }

    private List<String> alertTexts() {
        return health.alerts().stream().map(AdminAlert::text).toList();
    }

    private void failedLogin(Instant time, String address) {
        AuditLog entry = new AuditLog();
        entry.setCreatedAt(time);
        entry.setAction(AuditAction.LOGIN);
        entry.setSuccess(false);
        entry.setIpAddress(address);
        logs.save(entry);
    }

    // ===================== Phản hồi =====================

    @Test
    void feedbackIsAnonymousAndHandledByAdmins() throws Exception {
        MockHttpSession user = login("an@example.com", RoleName.USER);
        logs.deleteAll();

        mockMvc.perform(post("/feedback").with(csrf()).session(user).param("feature", "CV_EVALUATION").param("helpful", "true").param("message", " "))
                .andExpect(status().isNoContent());
        mockMvc.perform(post("/feedback").with(csrf()).session(user).param("feature", "INTERVIEW_REPORT").param("helpful", "false")
                .param("message", "Nhận xét <sai>")).andExpect(status().isNoContent());
        mockMvc.perform(post("/feedback").with(csrf()).session(user).param("feature", "CV_EVALUATION").param("helpful", "true")
                .param("message", "a".repeat(501))).andExpect(status().isBadRequest());
        assertThat(logs.count()).isZero();
        assertThat(feedback.countByHandledAtIsNull()).isEqualTo(1);

        MockHttpSession admin = admin();
        Feedback item = feedback.findAll().stream().filter(entry -> !entry.isHelpful()).findFirst().orElseThrow();
        mockMvc.perform(get("/admin/feedback").session(admin))
                .andExpect(content().string(containsString("Nhận xét &lt;sai&gt;")))
                .andExpect(content().string(not(containsString("an@example.com"))));
        mockMvc.perform(post("/admin/feedback/" + item.getId()).with(csrf()).session(admin).param("handled", "true").param("note", "Đã sửa"))
                .andExpect(redirectedUrl("/admin/feedback"));

        assertThat(feedback.countByHandledAtIsNull()).isZero();
        mockMvc.perform(get("/admin/feedback").param("handled", "true").session(admin))
                .andExpect(content().string(containsString("Đã sửa")));
    }

    // ===================== Người dùng và thời hạn =====================

    @Test
    void adminEndsSessionsAndResendsVerification() throws Exception {
        MockHttpSession admin = admin();
        MockHttpSession an = login("an@example.com", RoleName.USER);
        UserAccount account = users.findByEmail("an@example.com").orElseThrow();
        String url = "/admin/users/" + account.getId();

        mockMvc.perform(post(url + "/resend-verification").with(csrf()).session(admin)).andExpect(flash().attributeExists("error"));
        mockMvc.perform(post(url + "/end-sessions").with(csrf()).session(admin)).andExpect(flash().attributeExists("notice"));
        mockMvc.perform(get("/profile").session(an)).andExpect(redirectedUrl("/login?expired"));

        account.setEmailVerified(false);
        users.save(account);
        mockMvc.perform(get(url).session(admin)).andExpect(content().string(containsString("Gửi lại email xác nhận")));
        mockMvc.perform(post(url + "/resend-verification").with(csrf()).session(admin)).andExpect(flash().attributeExists("notice"));
        verify(mailService).sendLink(eq("an@example.com"), any(), any(), any());
    }

    @Test
    void oldStatisticsAndFeedbackAreRemoved() {
        Instant now = Instant.now();
        for (int days : new int[]{10, 366}) {
            interview(now.minus(Duration.ofDays(days)), InterviewStyle.SIMULATION, 1, 1, false);
            call(now.minus(Duration.ofDays(days)), AiTask.OTHER, "gemini", AiOutcome.SUCCESS, 1, 1, 1);
            Feedback entry = new Feedback();
            entry.setCreatedAt(now.minus(Duration.ofDays(days)));
            entry.setFeature(FeedbackFeature.CV_EVALUATION);
            feedback.save(entry);
        }

        personalData.removeExpiredData();

        assertThat(List.of(interviews.count(), aiCalls.count(), feedback.count())).containsOnly(1L);
    }
}
