package resumate.source;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import resumate.source.DTO.AuditBucket;
import resumate.source.DTO.AuditFilter;
import resumate.source.DTO.AuditItem;
import resumate.source.DTO.AuditView;
import resumate.source.DTO.EvaluationResponse;
import resumate.source.Model.AuditAction;
import resumate.source.Model.AuditLog;
import resumate.source.Model.RoleName;
import resumate.source.Model.UserAccount;
import resumate.source.Repository.AuditLogRepository;
import resumate.source.Repository.AccountTokenRepository;
import resumate.source.Repository.CvEvaluationRecordRepository;
import resumate.source.Repository.InterviewRecordRepository;
import resumate.source.Repository.RoleRepository;
import resumate.source.Repository.UserAccountRepository;
import resumate.source.Service.AccountMailService;
import resumate.source.Service.AuditService;
import resumate.source.Service.CloudinaryStorage;
import resumate.source.Service.EvaluateService;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phân quyền, quản lý người dùng và nhật ký thao tác.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AdminAndAuditTest {

    private static final String PASSWORD = "test-password";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserAccountRepository users;
    @Autowired
    private RoleRepository roles;
    @Autowired
    private AuditLogRepository logs;
    @Autowired
    private AuditService auditService;
    @Autowired
    private CvEvaluationRecordRepository evaluations;
    @Autowired
    private InterviewRecordRepository interviews;
    @Autowired
    private AccountTokenRepository tokens;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoBean
    private AccountMailService mailService;
    @MockitoBean
    private CloudinaryStorage storage;
    @MockitoBean
    private EvaluateService evaluateService;

    @BeforeEach
    void clearData() {
        interviews.deleteAll();
        evaluations.deleteAll();
        tokens.deleteAll();
        users.deleteAll();
        logs.deleteAll();
    }

    private UserAccount account(String email, RoleName... names) {
        UserAccount account = new UserAccount();
        account.setEmail(email);
        account.setDisplayName("Tên " + email);
        account.setPasswordHash(passwordEncoder.encode(PASSWORD));
        account.setEmailVerified(true);
        account.setCreatedAt(Instant.now());
        for (RoleName name : names) {
            account.getRoles().add(roles.findByName(name).orElseThrow());
        }
        return users.save(account);
    }

    private MockHttpSession login(String email) throws Exception {
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(post("/login").with(csrf()).session(session).param("email", email).param("password", PASSWORD))
                .andExpect(redirectedUrl("/profile"));
        return session;
    }

    private AuditLog lastLog() {
        return logs.findTop10ByOrderByCreatedAtDescIdDesc().getFirst();
    }

    @Test
    void onlyAdminsCanOpenAdminPages() throws Exception {
        account("an@example.com", RoleName.USER);
        account("admin@example.com", RoleName.USER, RoleName.ADMIN);
        MockHttpSession an = login("an@example.com");
        MockHttpSession admin = login("admin@example.com");

        for (String page : List.of("/admin", "/admin/users", "/admin/audit")) {
            mockMvc.perform(get(page)).andExpect(status().is3xxRedirection());
            mockMvc.perform(get(page).session(an)).andExpect(status().isForbidden());
            mockMvc.perform(get(page).session(admin)).andExpect(status().isOk());
        }

        mockMvc.perform(get("/profile").session(an)).andExpect(content().string(not(containsString("Trang quản trị"))));
        mockMvc.perform(get("/profile").session(admin)).andExpect(content().string(containsString("Trang quản trị")));
    }

    @Test
    void newAccountsAndOldAccountsGetTheUserRole() throws Exception {
        mockMvc.perform(post("/register").with(csrf()).param("displayName", "An").param("email", "an@example.com")
                .param("password", PASSWORD).param("confirmPassword", PASSWORD));
        UserAccount old = account("old@example.com");
        assertThat(old.getRoles()).isEmpty();

        assertThat(roles.grantUserToAccountsWithoutRole()).isEqualTo(1);

        for (String email : List.of("an@example.com", "old@example.com")) {
            assertThat(users.findByEmail(email).orElseThrow().getRoles())
                    .extracting(role -> role.getName()).containsExactly(RoleName.USER);
        }
        assertThat(jdbc.queryForObject("select count(*) from user_roles", Long.class)).isEqualTo(2);
    }

    @Test
    void searchFindsUsersByTextAndState() throws Exception {
        account("an@example.com", RoleName.USER);
        account("binh@example.com", RoleName.USER);
        account("admin@example.com", RoleName.USER, RoleName.ADMIN);
        MockHttpSession admin = login("admin@example.com");

        mockMvc.perform(get("/admin/users").session(admin).param("text", "BINH"))
                .andExpect(content().string(containsString("1 tài khoản")))
                .andExpect(content().string(containsString("binh@example.com")));
        mockMvc.perform(get("/admin/users").session(admin).param("filter", "ADMIN"))
                .andExpect(content().string(containsString("1 tài khoản")));
        mockMvc.perform(get("/admin/users").session(admin).param("filter", "LOCKED"))
                .andExpect(content().string(containsString("0 tài khoản")));
    }

    @Test
    void lockingEndsSessionsAndBlocksLogin() throws Exception {
        Long id = account("an@example.com", RoleName.USER).getId();
        account("admin@example.com", RoleName.USER, RoleName.ADMIN);
        MockHttpSession an = login("an@example.com");
        MockHttpSession admin = login("admin@example.com");

        mockMvc.perform(post("/admin/users/" + id + "/lock").with(csrf()).session(admin))
                .andExpect(redirectedUrl("/admin/users/" + id));
        assertThat(lastLog().getAction()).isEqualTo(AuditAction.ADMIN_LOCK_USER);
        assertThat(lastLog().getDetail()).isEqualTo("an@example.com");
        assertThat(lastLog().getUserEmail()).isEqualTo("admin@example.com");

        mockMvc.perform(get("/profile").session(an)).andExpect(redirectedUrl("/login?expired"));
        mockMvc.perform(post("/login").with(csrf()).param("email", "an@example.com").param("password", PASSWORD))
                .andExpect(redirectedUrl("/login?locked"));
        // Sai mật khẩu thì không cho biết tài khoản đang bị khóa.
        mockMvc.perform(post("/login").with(csrf()).param("email", "an@example.com").param("password", "sai"))
                .andExpect(redirectedUrl("/login?error"));

        mockMvc.perform(post("/admin/users/" + id + "/unlock").with(csrf()).session(admin));
        login("an@example.com");
    }

    @Test
    void grantingAndRevokingAdminTakesEffectAtNextLogin() throws Exception {
        Long id = account("an@example.com", RoleName.USER).getId();
        account("admin@example.com", RoleName.USER, RoleName.ADMIN);
        MockHttpSession admin = login("admin@example.com");

        mockMvc.perform(post("/admin/users/" + id + "/grant-admin").with(csrf()).session(admin));
        MockHttpSession an = login("an@example.com");
        mockMvc.perform(get("/admin").session(an)).andExpect(status().isOk());

        mockMvc.perform(post("/admin/users/" + id + "/revoke-admin").with(csrf()).session(admin));
        mockMvc.perform(get("/admin").session(an)).andExpect(redirectedUrl("/login?expired"));
        mockMvc.perform(get("/admin").session(login("an@example.com"))).andExpect(status().isForbidden());
    }

    @Test
    void changingUserFromTheListReturnsToTheSameList() throws Exception {
        Long id = account("an@example.com", RoleName.USER).getId();
        account("admin@example.com", RoleName.USER, RoleName.ADMIN);
        MockHttpSession admin = login("admin@example.com");

        mockMvc.perform(post("/admin/users/" + id + "/grant-admin").with(csrf()).session(admin)
                        .param("text", "a&n").param("filter", "ALL").param("page", "2"))
                .andExpect(redirectedUrl("/admin/users?text=a%26n&filter=ALL&page=2"));
        assertThat(users.findById(id).orElseThrow().isAdmin()).isTrue();
        mockMvc.perform(get("/admin/users/" + id).session(admin)).andExpect(status().isOk())
                .andExpect(content().string(containsString("/admin/users/" + id + "/revoke-admin")));
    }

    @Test
    void adminCannotLockDemoteOrDeleteThemself() throws Exception {
        Long id = account("admin@example.com", RoleName.USER, RoleName.ADMIN).getId();
        MockHttpSession admin = login("admin@example.com");

        for (String action : List.of("lock", "revoke-admin", "delete")) {
            mockMvc.perform(post("/admin/users/" + id + "/" + action).with(csrf()).session(admin))
                    .andExpect(flash().attribute("error", containsString("Bạn không thể tự")));
            assertThat(lastLog().isSuccess()).isFalse();

            // Trang mở ngay sau đó có hiện lại thông báo lỗi, nhưng bản thân nó không thất bại.
            mockMvc.perform(get("/admin/users/" + id).session(admin))
                    .andExpect(content().string(containsString("Bạn không thể tự")));
            assertThat(lastLog().getAction()).isEqualTo(AuditAction.ADMIN_VIEW_USER);
            assertThat(lastLog().isSuccess()).isTrue();
        }

        UserAccount account = users.findById(id).orElseThrow();
        assertThat(account.isAdmin()).isTrue();
        assertThat(account.isLocked()).isFalse();
    }

    @Test
    void deletingUserRemovesDataButKeepsAuditLog() throws Exception {
        when(evaluateService.evaluate(any())).thenReturn(EvaluationResponse.builder().evaluationScore(64)
                .summary("").strengths(List.of()).weaknesses(List.of()).improvements(List.of()).build());
        UserAccount target = account("an@example.com", RoleName.USER);
        target.setCvPublicId("cv-1");
        users.save(target);
        account("admin@example.com", RoleName.USER, RoleName.ADMIN);
        MockHttpSession an = login("an@example.com");
        mockMvc.perform(multipart("/cv-evaluation").with(csrf()).session(an).param("cvText", "CV").param("jdText", "JD"));
        assertThat(evaluations.count()).isEqualTo(1);

        mockMvc.perform(post("/admin/users/" + target.getId() + "/delete").with(csrf()).session(login("admin@example.com")))
                .andExpect(redirectedUrl("/admin/users"));

        assertThat(users.findByEmail("an@example.com")).isEmpty();
        assertThat(evaluations.count()).isZero();
        verify(storage).deleteCv("cv-1");
        mockMvc.perform(get("/profile").session(an)).andExpect(redirectedUrl("/login?expired"));
        assertThat(logs.findAll()).extracting(AuditLog::getUserEmail).contains("an@example.com");
    }

    @Test
    void userActionsAreRecordedWithoutSecrets() throws Exception {
        account("an@example.com", RoleName.USER);
        mockMvc.perform(post("/login").with(csrf()).param("email", "an@example.com").param("password", "sai-mat-khau"));
        assertThat(lastLog().getAction()).isEqualTo(AuditAction.LOGIN);
        assertThat(lastLog().isSuccess()).isFalse();
        assertThat(lastLog().getUserEmail()).isEqualTo("an@example.com");

        mockMvc.perform(post("/login").with(csrf()).param("email", "go-nham-mat-khau").param("password", "x"));
        assertThat(lastLog().getUserEmail()).isNull();

        MockHttpSession an = login("an@example.com");
        assertThat(lastLog().isSuccess()).isTrue();

        mockMvc.perform(post("/profile").with(csrf()).session(an).param("displayName", "An").param("phone", "abc"));
        assertThat(lastLog().getAction()).isEqualTo(AuditAction.UPDATE_PROFILE);
        assertThat(lastLog().isSuccess()).isFalse();
        assertThat(lastLog().getDetail()).isEqualTo("Số điện thoại không hợp lệ");

        mockMvc.perform(post("/profile").with(csrf()).session(an).param("displayName", "An").param("phone", ""));
        assertThat(lastLog().getDetail()).isNull();
        assertThat(lastLog().isSuccess()).isTrue();
        assertThat(lastLog().getIpAddress()).isEqualTo("127.0.0.1");

        mockMvc.perform(post("/verify-email").with(csrf()).param("token", "sai"));
        assertThat(lastLog().getAction()).isEqualTo(AuditAction.VERIFY_EMAIL);
        assertThat(lastLog().isSuccess()).isFalse();

        mockMvc.perform(post("/logout").with(csrf()).session(an));
        assertThat(lastLog().getAction()).isEqualTo(AuditAction.LOGOUT);
        assertThat(lastLog().getUserEmail()).isEqualTo("an@example.com");

        assertThat(logs.findAll()).extracting(AuditLog::getDetail)
                .noneMatch(detail -> detail != null && (detail.contains("mat-khau") || detail.contains(PASSWORD)));
    }

    private void logAt(String time, String email) {
        AuditLog entry = new AuditLog();
        entry.setCreatedAt(Instant.parse(time));
        entry.setAction(AuditAction.LOGIN);
        entry.setUserEmail(email);
        entry.setSuccess(true);
        logs.save(entry);
    }

    @Test
    void logIsFilteredByVietnameseDayHourAndMinute() {
        LocalDate day = LocalDate.of(2026, 3, 10);
        logAt("2026-03-09T16:59:59Z", "an@example.com");   // 23:59:59 ngày 09
        logAt("2026-03-09T17:00:00Z", "an@example.com");   // 00:00 ngày 10
        logAt("2026-03-10T07:05:10Z", "an@example.com");   // 14:05
        logAt("2026-03-10T07:05:59Z", "binh@example.com"); // 14:05
        logAt("2026-03-10T07:06:00Z", "an@example.com");   // 14:06

        AuditView byDay = auditService.view(new AuditFilter(null, null, day, null, null), 0);
        assertThat(byDay.total()).isEqualTo(4);
        assertThat(byDay.buckets()).hasSize(24);
        assertThat(byDay.buckets().get(0).count()).isEqualTo(1);
        assertThat(byDay.buckets().get(14).count()).isEqualTo(3);
        assertThat(byDay.buckets().get(14).url()).isEqualTo("/admin/audit?day=2026-03-10&hour=14");
        assertThat(byDay.items()).extracting(AuditItem::hourText)
                .containsExactly("10/03/2026, 14 giờ", "10/03/2026, 14 giờ", "10/03/2026, 14 giờ", "10/03/2026, 0 giờ");

        AuditView byHour = auditService.view(new AuditFilter(null, null, day, 14, null), 0);
        assertThat(byHour.total()).isEqualTo(3);
        assertThat(byHour.buckets()).hasSize(60).extracting(AuditBucket::count).startsWith(0L, 0L, 0L, 0L, 0L, 2L, 1L);

        AuditView byMinute = auditService.view(new AuditFilter("AN@", null, day, 14, 5), 0);
        assertThat(byMinute.items()).extracting(AuditItem::timeText).containsExactly("14:05:10");
    }

    @Test
    void filterUrlIsEncodedAndIgnoresInvalidTime() {
        AuditFilter filter = new AuditFilter("a&b=c+d@example.com", AuditAction.LOGIN, null, 99, 5);
        assertThat(filter.url(2)).isEqualTo("/admin/audit?user=a%26b%3Dc%2Bd%40example.com&action=LOGIN&page=2");
    }
}
