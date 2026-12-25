package resumate.source;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import resumate.source.Model.AccountToken;
import resumate.source.Model.AccountTokenType;
import resumate.source.Model.RoleName;
import resumate.source.Model.UserAccount;
import resumate.source.Repository.AccountTokenRepository;
import resumate.source.Repository.CvEvaluationRecordRepository;
import resumate.source.Repository.InterviewRecordRepository;
import resumate.source.Repository.UserAccountRepository;
import resumate.source.Service.AccountService;
import resumate.source.Service.AccountMailService;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * Xác nhận email, quên mật khẩu và đổi mật khẩu.
 */
@SpringBootTest(properties = "resumate.admin-email= An@Example.com")
@AutoConfigureMockMvc
class AccountEmailTest {

    private static final String EMAIL = "an@example.com";
    private static final String PASSWORD = "test-password";
    private static final String NEW_PASSWORD = "new-test-password";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserAccountRepository users;
    @Autowired
    private AccountTokenRepository tokens;
    @Autowired
    private InterviewRecordRepository interviewRecords;
    @Autowired
    private CvEvaluationRecordRepository evaluationRecords;
    @Autowired
    private AccountService accountService;
    @MockitoBean
    private AccountMailService mailService;

    @BeforeEach
    void register() throws Exception {
        interviewRecords.deleteAll();
        evaluationRecords.deleteAll();
        tokens.deleteAll();
        users.deleteAll();
        submit("/register", "displayName", "An", "email", EMAIL, "password", PASSWORD, "confirmPassword", PASSWORD)
                .andExpect(redirectedUrl("/check-email"));
    }

    private ResultActions submit(String path, String... params) throws Exception {
        return submit(new MockHttpSession(), path, params);
    }

    private ResultActions submit(MockHttpSession session, String path, String... params) throws Exception {
        var request = post(path).with(csrf()).session(session);
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mockMvc.perform(request);
    }

    private ResultActions login(MockHttpSession session, String password) throws Exception {
        return submit(session, "/login", "email", EMAIL, "password", password);
    }

    private String lastToken(AccountTokenType type) {
        ArgumentCaptor<String> token = ArgumentCaptor.forClass(String.class);
        verify(mailService, atLeastOnce()).sendLink(eq(EMAIL), eq("An"), eq(type), token.capture());
        return token.getValue();
    }

    private void verifyEmail() throws Exception {
        submit("/verify-email", "token", lastToken(AccountTokenType.VERIFY_EMAIL))
                .andExpect(redirectedUrl("/login?verified"));
    }

    @Test
    void loginRequiresVerifiedEmail() throws Exception {
        login(new MockHttpSession(), PASSWORD).andExpect(redirectedUrl("/login?unverified"));
        // Sai mật khẩu thì không tiết lộ tài khoản đang chờ xác nhận.
        login(new MockHttpSession(), "sai-mat-khau").andExpect(redirectedUrl("/login?error"));

        // Chỉ mở liên kết (ví dụ hộp thư tự quét) thì chưa xác nhận và không làm hỏng liên kết.
        String token = lastToken(AccountTokenType.VERIFY_EMAIL);
        mockMvc.perform(get("/verify-email").param("token", token)).andExpect(view().name("confirmLink"));
        login(new MockHttpSession(), PASSWORD).andExpect(redirectedUrl("/login?unverified"));

        verifyEmail();
        login(new MockHttpSession(), PASSWORD).andExpect(redirectedUrl("/profile"));

        // Dùng lại lần hai thì bị từ chối.
        submit("/verify-email", "token", token).andExpect(view().name("invalidLink"));
    }

    @Test
    void theConfiguredAdminIsAppointedOnlyAfterVerifyingTheEmail() throws Exception {
        accountService.grantConfiguredAdmin();
        assertThat(users.findByEmail(EMAIL).orElseThrow().isAdmin()).isFalse();

        verifyEmail();
        UserAccount account = users.findByEmail(EMAIL).orElseThrow();
        assertThat(account.isAdmin()).isTrue();

        // Tài khoản đã xác nhận từ trước được cấp quyền khi khởi động.
        account.getRoles().removeIf(role -> role.getName() == RoleName.ADMIN);
        users.save(account);
        accountService.grantConfiguredAdmin();
        assertThat(users.findByEmail(EMAIL).orElseThrow().isAdmin()).isTrue();
    }

    @Test
    void tokenIsStoredHashedExpiresAndOnlyWorksForItsPurpose() throws Exception {
        String token = lastToken(AccountTokenType.VERIFY_EMAIL);
        AccountToken stored = tokens.findAll().getFirst();
        assertThat(stored.getTokenHash()).hasSize(64).isNotEqualTo(token);

        mockMvc.perform(get("/reset-password").param("token", token)).andExpect(view().name("invalidLink"));
        submit("/reset-password", "token", token, "password", NEW_PASSWORD, "confirmPassword", NEW_PASSWORD)
                .andExpect(view().name("invalidLink"));

        stored.setExpiresAt(Instant.now().minusSeconds(1));
        tokens.save(stored);
        submit("/verify-email", "token", token).andExpect(view().name("invalidLink"));
        mockMvc.perform(get("/verify-email")).andExpect(view().name("invalidLink"));
    }

    @Test
    void emailsAreLimitedToOnePerMinute() throws Exception {
        submit("/resend-verification", "email", EMAIL).andExpect(redirectedUrl("/check-email"));
        verify(mailService, times(1)).sendLink(any(), any(), any(), any());

        AccountToken stored = tokens.findAll().getFirst();
        stored.setCreatedAt(Instant.now().minusSeconds(61));
        tokens.save(stored);
        String oldToken = lastToken(AccountTokenType.VERIFY_EMAIL);

        submit("/resend-verification", "email", EMAIL);
        assertThat(lastToken(AccountTokenType.VERIFY_EMAIL)).isNotEqualTo(oldToken);
        submit("/verify-email", "token", oldToken).andExpect(view().name("invalidLink"));
        verifyEmail();
    }

    @Test
    void forgotPasswordResetsPasswordAndEndsOldSessions() throws Exception {
        verifyEmail();
        MockHttpSession oldSession = new MockHttpSession();
        login(oldSession, PASSWORD);
        mockMvc.perform(get("/profile").session(oldSession)).andExpect(status().isOk());

        // Email không tồn tại cũng nhận cùng một phản hồi.
        submit("/forgot-password", "email", "none@example.com").andExpect(redirectedUrl("/check-email"));
        verify(mailService, never()).sendLink(eq("none@example.com"), any(), any(), any());

        submit("/forgot-password", "email", EMAIL).andExpect(redirectedUrl("/check-email"));
        String token = lastToken(AccountTokenType.RESET_PASSWORD);

        // Nhập sai thì liên kết vẫn dùng được.
        submit("/reset-password", "token", token, "password", NEW_PASSWORD, "confirmPassword", "khac")
                .andExpect(model().attribute("error", "Mật khẩu nhập lại không khớp"))
                .andExpect(content().string(containsString(token)));
        submit("/reset-password", "token", token, "password", NEW_PASSWORD, "confirmPassword", NEW_PASSWORD)
                .andExpect(redirectedUrl("/login?passwordChanged"));

        mockMvc.perform(get("/profile").session(oldSession)).andExpect(redirectedUrl("/login?expired"));
        login(new MockHttpSession(), PASSWORD).andExpect(redirectedUrl("/login?error"));
        login(new MockHttpSession(), NEW_PASSWORD).andExpect(redirectedUrl("/profile"));
        submit("/reset-password", "token", token, "password", PASSWORD, "confirmPassword", PASSWORD)
                .andExpect(view().name("invalidLink"));
    }

    @Test
    void changedPasswordTakesEffectOnlyAfterEmailConfirmation() throws Exception {
        verifyEmail();
        MockHttpSession session = new MockHttpSession();
        login(session, PASSWORD);

        submit(session, "/profile/password", "currentPassword", "sai-mat-khau",
                "password", NEW_PASSWORD, "confirmPassword", NEW_PASSWORD)
                .andExpect(flash().attribute("error", "Mật khẩu hiện tại không đúng"));
        verify(mailService, never()).sendLink(any(), any(), eq(AccountTokenType.CHANGE_PASSWORD), any());

        submit(session, "/profile/password", "currentPassword", PASSWORD,
                "password", NEW_PASSWORD, "confirmPassword", NEW_PASSWORD)
                .andExpect(flash().attributeExists("notice"));
        login(new MockHttpSession(), NEW_PASSWORD).andExpect(redirectedUrl("/login?error"));
        login(new MockHttpSession(), PASSWORD).andExpect(redirectedUrl("/profile"));

        submit("/confirm-password", "token", lastToken(AccountTokenType.CHANGE_PASSWORD))
                .andExpect(redirectedUrl("/login?passwordChanged"));
        mockMvc.perform(get("/profile").session(session)).andExpect(redirectedUrl("/login?expired"));
        login(new MockHttpSession(), NEW_PASSWORD).andExpect(redirectedUrl("/profile"));
        login(new MockHttpSession(), PASSWORD).andExpect(redirectedUrl("/login?error"));
    }
}
