package resumate.source.Configuration;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.AuditAction;
import resumate.source.Service.AuditService;
import resumate.source.Service.GoogleAccountService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.session.HttpSessionEventPublisher;

import java.io.IOException;
import java.time.Clock;

/**
 * Đăng nhập bằng email/mật khẩu và Google. Khách vẫn đánh giá CV, phỏng vấn thử và tìm việc được;
 * lịch sử, CV tìm việc, ứng tuyển và đăng tin cần đăng nhập.
 */
@Configuration
public class SecurityConfiguration {

    @Bean
    static PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    static SessionRegistry sessionRegistry() {
        return new SessionRegistryImpl();
    }

    // Báo cho SessionRegistry khi phiên kết thúc hoặc đổi ID.
    @Bean
    static HttpSessionEventPublisher httpSessionEventPublisher() {
        return new HttpSessionEventPublisher();
    }

    @Bean
    static LoginThrottle loginThrottle() {
        return new LoginThrottle(Clock.systemUTC());
    }

    /**
     * Kiểm tra khóa tài khoản và email đã xác nhận SAU khi kiểm tra mật khẩu, để người không biết mật khẩu
     * không dò được trạng thái của tài khoản.
     */
    @Bean
    static AuthenticationProvider passwordAuthenticationProvider(UserDetailsService users, PasswordEncoder encoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(encoder);
        provider.setPreAuthenticationChecks(user -> { });
        provider.setPostAuthenticationChecks(user -> {
            if (!user.isAccountNonLocked()) {
                throw new LockedException("Tài khoản đã bị khóa");
            }

            if (!user.isEnabled()) {
                throw new DisabledException("Email chưa được xác nhận");
            }
        });
        return provider;
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            LoginSuccessHandler successHandler,
            GoogleAccountService googleAccountService,
            SessionRegistry sessionRegistry,
            AuditService auditService,
            LoginThrottle throttle,
            @Value("${resumate.google.client-id:}") String googleClientId,
            @Value("${resumate.google.client-secret:}") String googleClientSecret) throws Exception {

        // Đọc token ngay từ đầu request, trước khi trang bắt đầu được gửi đi.
        XorCsrfTokenRequestAttributeHandler csrfHandler = new XorCsrfTokenRequestAttributeHandler();
        csrfHandler.setCsrfRequestAttributeName(null);

        http.authorizeHttpRequests(requests -> requests
                        .requestMatchers("/admin", "/admin/**").hasRole("ADMIN")
                        .requestMatchers("/profile", "/profile/**", "/candidate/**", "/jobs/*/apply").authenticated()
                        // Quyền với từng công ty và tin tuyển dụng được kiểm tra trong service.
                        .requestMatchers("/recruiter", "/recruiter/**").authenticated()
                        .anyRequest().permitAll())
                // Trang tài khoản hiện bản xem trước CV trong iframe; trang web khác vẫn không nhúng được.
                .headers(headers -> headers
                        .frameOptions(frame -> frame.sameOrigin())
                        .contentSecurityPolicy(policy -> policy.policyDirectives(ContentPolicy.PAGES))
                        // Liên kết xác nhận email chứa mã bí mật, không để lộ cho trang khác.
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.SAME_ORIGIN))
                        .permissionsPolicyHeader(permissions -> permissions
                                .policy("microphone=(self), camera=(), geolocation=(), payment=()")))
                .csrf(csrf -> csrf
                        // Lưu trong cookie để form mở lâu (hết phiên) vẫn gửi được.
                        .csrfTokenRepository(new CookieCsrfTokenRepository())
                        .csrfTokenRequestHandler(csrfHandler)
                        // sendBeacon không gửi được header. API này chỉ nhận ID ngẫu nhiên không đoán được
                        // của chính người dùng, và cookie phiên là SameSite=Lax.
                        .ignoringRequestMatchers("/api/interview/live/**"))
                .addFilterBefore(this::redirectOversizedUpload, CsrfFilter.class)
                .addFilterBefore((request, response, chain) -> blockPasswordGuessing(
                                request, response, chain, throttle, auditService),
                        UsernamePasswordAuthenticationFilter.class)
                .formLogin(login -> login
                        .loginPage("/login")
                        .usernameParameter("email")
                        .failureHandler((request, response, exception) ->
                                passwordLoginFailed(request, response, exception, throttle, auditService))
                        .successHandler((request, response, authentication) -> {
                            throttle.succeeded(request.getParameter("email"), request.getRemoteAddr());
                            successHandler.onAuthenticationSuccess(request, response, authentication);
                        }))
                // Theo dõi phiên đăng nhập (không giới hạn số lượng) để kết thúc các phiên cũ khi đổi mật khẩu.
                .sessionManagement(sessions -> sessions.sessionConcurrency(concurrency -> concurrency
                        .maximumSessions(-1)
                        .sessionRegistry(sessionRegistry)
                        .expiredUrl("/login?expired")))
                .logout(logout -> logout
                        .addLogoutHandler((request, response, authentication) -> {
                            if (authentication != null
                                    && authentication.getPrincipal() instanceof AccountPrincipal account) {
                                auditService.record(AuditAction.LOGOUT, account.getUserId(), null, true,
                                        request.getRemoteAddr());
                            }
                        })
                        .logoutSuccessUrl("/"));

        // Chưa cấu hình Google thì chỉ có đăng nhập bằng mật khẩu.
        if (!googleClientId.isBlank()) {
            http.oauth2Login(login -> login
                    .loginPage("/login")
                    .clientRegistrationRepository(new InMemoryClientRegistrationRepository(
                            CommonOAuth2Provider.GOOGLE.getBuilder("google")
                                    .clientId(googleClientId.trim())
                                    .clientSecret(googleClientSecret.trim())
                                    .build()))
                    .authorizedClientRepository(new HttpSessionOAuth2AuthorizedClientRepository())
                    .userInfoEndpoint(userInfo -> userInfo.oidcUserService(googleAccountService))
                    .successHandler(successHandler)
                    .failureHandler((request, response, exception) ->
                            googleLoginFailed(request, response, exception, auditService)));
        }

        return http.build();
    }

    private static void blockPasswordGuessing(ServletRequest servletRequest, ServletResponse servletResponse,
                                              FilterChain chain, LoginThrottle throttle,
                                              AuditService auditService) throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) servletRequest;
        String path = request.getRequestURI().substring(request.getContextPath().length());

        if ("POST".equals(request.getMethod()) && "/login".equals(path)
                && throttle.isBlocked(request.getParameter("email"), request.getRemoteAddr())) {
            auditService.recordFailedLogin(request.getParameter("email"), "Sai mật khẩu quá nhiều lần",
                    request.getRemoteAddr());
            ((HttpServletResponse) servletResponse).sendRedirect(request.getContextPath() + "/login?throttled");
            return;
        }

        chain.doFilter(servletRequest, servletResponse);
    }

    private static void passwordLoginFailed(HttpServletRequest request, HttpServletResponse response,
                                            AuthenticationException exception, LoginThrottle throttle,
                                            AuditService auditService) throws IOException {
        String reason = exception instanceof LockedException ? "locked"
                : exception instanceof DisabledException ? "unverified"
                : "error";

        if ("error".equals(reason)) {
            throttle.failed(request.getParameter("email"), request.getRemoteAddr());
        }

        auditService.recordFailedLogin(request.getParameter("email"), switch (reason) {
            case "locked" -> "Tài khoản đang bị khóa";
            case "unverified" -> "Email chưa được xác nhận";
            default -> "Sai email hoặc mật khẩu";
        }, request.getRemoteAddr());
        response.sendRedirect(request.getContextPath() + "/login?" + reason);
    }

    private static void googleLoginFailed(HttpServletRequest request, HttpServletResponse response,
                                          AuthenticationException exception,
                                          AuditService auditService) throws IOException {
        String code = exception instanceof OAuth2AuthenticationException oauth
                ? oauth.getError().getErrorCode()
                : "";
        String reason = GoogleAccountService.EMAIL_TAKEN.equals(code)
                || GoogleAccountService.EMAIL_UNVERIFIED.equals(code)
                || GoogleAccountService.ACCOUNT_LOCKED.equals(code) ? code : "failed";

        auditService.record(AuditAction.LOGIN, null, "Google: " + reason, false, request.getRemoteAddr());

        response.sendRedirect(request.getContextPath() + "/login?google=" + reason);
    }

    /**
     * CsrfFilter là nơi đầu tiên đọc form. File quá lớn làm Tomcat ném lỗi ngay tại đó,
     * nên phải bắt trước để quay lại form kèm thông báo thay vì hiện trang lỗi 413.
     */
    private void redirectOversizedUpload(ServletRequest servletRequest, ServletResponse servletResponse,
                                         FilterChain chain) throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) servletRequest;
        String contentType = request.getContentType();

        if (contentType != null && contentType.startsWith("multipart/")) {
            try {
                request.getParameterMap();
            } catch (IllegalStateException exception) {
                String path = request.getRequestURI().substring(request.getContextPath().length());
                String page = path.startsWith("/interview/live") ? "/interview/live/setup"
                        : path.startsWith("/profile") ? "/profile"
                        : path.startsWith("/candidate") ? "/candidate/cv"
                        : path.startsWith("/jobs") ? "/jobs/recommend"
                        : path.startsWith("/admin") ? "/admin/index"
                        : "/cv-evaluation";
                ((HttpServletResponse) servletResponse)
                        .sendRedirect(request.getContextPath() + page + "?uploadError");
                return;
            }
        }

        chain.doFilter(servletRequest, servletResponse);
    }
}
