package resumate.source;

import org.junit.jupiter.api.AfterEach;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import resumate.source.Model.AuditAction;
import resumate.source.Model.AuditLog;
import resumate.source.Model.CvEvaluationRecord;
import resumate.source.Model.RoleName;
import resumate.source.Model.UserAccount;
import resumate.source.Repository.AccountTokenRepository;
import resumate.source.Repository.AuditLogRepository;
import resumate.source.Repository.CvEvaluationRecordRepository;
import resumate.source.Repository.InterviewRecordRepository;
import resumate.source.Repository.RoleRepository;
import resumate.source.Repository.UserAccountRepository;
import resumate.source.Service.AccountMailService;
import resumate.source.Service.CloudinaryStorage;
import resumate.source.Service.PersonalDataService;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Quyền riêng tư và truy cập qua HTTP: xóa dữ liệu, thời hạn lưu, dò mật khẩu, chính sách nội dung.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PrivacyAndAccessTest {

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
    private AccountTokenRepository tokens;
    @Autowired
    private InterviewRecordRepository interviews;
    @Autowired
    private CvEvaluationRecordRepository evaluations;
    @Autowired
    private PersonalDataService personalData;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoBean
    private AccountMailService mailService;
    @MockitoBean
    private CloudinaryStorage storage;

    @BeforeEach
    @AfterEach
    void clearData() {
        interviews.deleteAll();
        evaluations.deleteAll();
        tokens.deleteAll();
        logs.deleteAll();
        users.deleteAll();
    }

    // ===================== Hỗ trợ =====================

    private MockHttpSession user(String email, RoleName... extra) throws Exception {
        UserAccount account = new UserAccount();
        account.setEmail(email);
        account.setDisplayName("Tên " + email.substring(0, email.indexOf('@')));
        account.setPasswordHash(passwordEncoder.encode(PASSWORD));
        account.setEmailVerified(true);
        account.setCreatedAt(Instant.now());
        account.getRoles().add(roles.findByName(RoleName.USER).orElseThrow());
        for (RoleName role : extra) {
            account.getRoles().add(roles.findByName(role).orElseThrow());
        }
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
        return mockMvc.perform(session == null ? get(url) : get(url).session(session));
    }

    private void evaluation(String email, Instant createdAt) {
        CvEvaluationRecord evaluation = new CvEvaluationRecord();
        evaluation.setId(UUID.randomUUID().toString());
        evaluation.setUser(users.findByEmail(email).orElseThrow());
        evaluation.setTitle("Kế toán");
        evaluation.setDetail("");
        evaluation.setScore(70);
        evaluation.setResult("{}");
        evaluation.setCreatedAt(createdAt);
        evaluations.save(evaluation);
    }

    // ===================== Xóa dữ liệu =====================

    @Test
    void historyIsRemovedOnRequestAndWithTheAccount() throws Exception {
        MockHttpSession admin = user("admin@example.com", RoleName.ADMIN);
        MockHttpSession person = user("an@example.com");

        evaluation("an@example.com", Instant.now());
        send(person, "/profile/data/delete").andExpect(flash().attributeExists("notice"));
        assertThat(evaluations.count()).isZero();
        open(person, "/profile").andExpect(status().isOk());

        evaluation("an@example.com", Instant.now());
        send(admin, "/admin/users/" + id("an@example.com") + "/delete").andExpect(redirectedUrl("/admin/users"));
        assertThat(evaluations.count()).isZero();
        assertThat(users.count()).isEqualTo(1);
    }

    @Test
    void historyAndLogsHaveTheirOwnRetentionPeriod() throws Exception {
        user("an@example.com");
        evaluation("an@example.com", Instant.now().minus(Duration.ofDays(181)));
        evaluation("an@example.com", Instant.now().minus(Duration.ofDays(179)));

        AuditLog old = logs.findAll().getFirst();
        old.setCreatedAt(Instant.now().minus(Duration.ofDays(366)));
        logs.save(old);
        long count = logs.count();

        personalData.removeExpiredData();
        assertThat(evaluations.count()).isEqualTo(1);
        assertThat(logs.count()).isEqualTo(count - 1);
    }

    /**
     * CSDL tạo bởi bản có phần tuyển dụng: khóa ngoại của các bảng cũ không được chặn việc xóa tài khoản.
     */
    @Test
    void accountsWithDataFromTheOldRecruitingTablesCanStillBeDeleted() throws Exception {
        MockHttpSession owner = user("sep@example.com");
        MockHttpSession candidate = user("ungvien@example.com");
        MockHttpSession other = user("khac@example.com");
        List<String> tables = List.of("job_applications", "candidate_cvs", "job_requirements", "job_postings", "companies");

        try {
            jdbc.execute("create table companies (id bigint primary key, owner_id bigint not null references users (id))");
            jdbc.execute("create table job_postings (id bigint primary key, company_id bigint references companies (id))");
            jdbc.execute("create table job_requirements (job_id bigint not null references job_postings (id))");
            jdbc.execute("create table candidate_cvs (user_id bigint not null references users (id))");
            jdbc.execute("create table job_applications (job_id bigint not null references job_postings (id), candidate_id bigint not null references users (id))");
            jdbc.update("insert into companies values (1, ?)", id("sep@example.com"));
            // Tin 2 là dữ liệu mô phỏng, không thuộc công ty nào.
            jdbc.update("insert into job_postings values (1, 1), (2, null)");
            jdbc.update("insert into job_requirements values (1), (2)");
            for (String email : List.of("ungvien@example.com", "khac@example.com")) {
                jdbc.update("insert into candidate_cvs values (?)", id(email));
                jdbc.update("insert into job_applications values (1, ?)", id(email));
            }

            send(candidate, "/profile/data/delete").andExpect(flash().attributeExists("notice"));
            assertThat(rows(tables)).containsExactly(1, 1, 2, 2, 1);
            send(candidate, "/profile/delete", "email", "ungvien@example.com").andExpect(redirectedUrl("/login?deleted"));
            send(owner, "/profile/delete", "email", "sep@example.com").andExpect(redirectedUrl("/login?deleted"));
            assertThat(rows(tables)).as("chỉ còn tin không thuộc công ty nào và CV của người khác").containsExactly(0, 1, 1, 1, 0);
            send(other, "/profile/delete", "email", "khac@example.com").andExpect(redirectedUrl("/login?deleted"));
            assertThat(users.count()).isZero();
        } finally {
            tables.forEach(table -> jdbc.execute("drop table if exists " + table));
        }
    }

    private List<Integer> rows(List<String> tables) {
        return tables.stream().map(table -> jdbc.queryForObject("select count(*) from " + table, Integer.class)).toList();
    }

    @Test
    void peopleCanDeleteTheirOwnAccountAfterTypingTheirEmail() throws Exception {
        MockHttpSession candidate = user("ungvien@example.com");

        send(candidate, "/profile/delete", "email", "nham@example.com").andExpect(flash().attributeExists("error"));
        assertThat(users.count()).isEqualTo(1);
        open(candidate, "/profile?displayName=Khac").andExpect(content().string(not(containsString("Khac"))));

        send(candidate, "/profile/delete", "email", " UngVien@example.com").andExpect(redirectedUrl("/login?deleted"));
        assertThat(users.count()).isZero();
        assertThat(candidate.isInvalid()).isTrue();
        assertThat(logs.findAll()).anyMatch(log -> log.getAction() == AuditAction.DELETE_ACCOUNT && log.isSuccess());

        MockHttpSession admin = user("admin@example.com", RoleName.ADMIN);
        send(admin, "/profile/delete", "email", "admin@example.com").andExpect(flash().attributeExists("error"));
        assertThat(users.count()).as("quản trị viên không tự xóa được").isEqualTo(1);
    }

    // ===================== Truy cập =====================

    @Test
    void visitorsAreToldWhereTheirCvGoesBeforeTheySendIt() throws Exception {
        for (String page : List.of("/cv-evaluation", "/interview/live/setup")) {
            open(null, page).andExpect(content().string(allOf(containsString("Google Gemini"), containsString("href=\"/privacy\""))));
        }
    }

    @Test
    void privacyAndTermsAreLinkedWhereverConsentIsAsked() throws Exception {
        open(null, "/terms").andExpect(status().isOk());
        for (String page : List.of("/", "/register", "/terms")) {
            open(null, page).andExpect(content().string(containsString("href=\"/privacy\"")));
        }
    }

    @Test
    void everyPageTellsTheBrowserToRunOnlyOurOwnCode() throws Exception {
        for (String page : List.of("/", "/cv-evaluation", "/login", "/khong-co-trang-nay")) {
            open(null, page)
                    .andExpect(header().string("Content-Security-Policy", containsString("script-src 'self';")))
                    .andExpect(header().string("Referrer-Policy", "same-origin"))
                    .andExpect(header().string("Permissions-Policy", containsString("microphone=(self)")));
        }
    }

    @Test
    void repeatedWrongPasswordsAreBlockedEvenWithTheRightPasswordAfterwards() throws Exception {
        user("domatkhau@example.com");

        for (int attempt = 0; attempt < 5; attempt++) {
            mockMvc.perform(post("/login").with(csrf()).param("email", "domatkhau@example.com").param("password", "sai"))
                    .andExpect(redirectedUrl("/login?error"));
        }

        mockMvc.perform(post("/login").with(csrf()).param("email", "domatkhau@example.com").param("password", PASSWORD))
                .andExpect(redirectedUrl("/login?throttled"));
        open(null, "/login?throttled").andExpect(content().string(containsString("thử lại sau 15 phút")));
    }

    @Test
    void recruitingPagesAreGoneAndOldLogEntriesStayReadable() throws Exception {
        MockHttpSession admin = user("admin@example.com", RoleName.ADMIN);
        for (String page : List.of("/jobs", "/jobs/recommend", "/candidate/cv", "/candidate/applications",
                "/recruiter/jobs", "/admin/companies", "/admin/jobs", "/admin/index")) {
            open(admin, page).andExpect(status().isNotFound());
        }

        AuditLog old = logs.findAll().getFirst();
        old.setAction(AuditAction.APPLY_JOB);
        logs.save(old);
        open(admin, "/admin/audit").andExpect(status().isOk()).andExpect(content().string(allOf(
                containsString("<td>Ứng tuyển</td>"), not(containsString("value=\"APPLY_JOB\"")))));
    }
}
