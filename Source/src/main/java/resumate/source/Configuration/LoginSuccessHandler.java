package resumate.source.Configuration;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.AuditAction;
import resumate.source.Model.GoogleAccountPrincipal;
import resumate.source.Service.AuditService;
import resumate.source.Service.HistoryService;

import java.io.IOException;

/**
 * Sau khi đăng nhập (mật khẩu hoặc Google): giữ lại các buổi phỏng vấn vừa làm lúc chưa đăng nhập,
 * rồi mở trang người dùng định vào, mặc định là trang tài khoản.
 */
@Component
public class LoginSuccessHandler extends SavedRequestAwareAuthenticationSuccessHandler {

    private final HistoryService historyService;
    private final AuditService auditService;

    public LoginSuccessHandler(HistoryService historyService, AuditService auditService) {
        this.historyService = historyService;
        this.auditService = auditService;
        setDefaultTargetUrl("/profile");
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {
        if (authentication.getPrincipal() instanceof AccountPrincipal account) {
            auditService.record(AuditAction.LOGIN, account.getUserId(),
                    account instanceof GoogleAccountPrincipal ? "Google" : "Mật khẩu", true, request.getRemoteAddr());
            historyService.claimGuestInterviews(request.getSession().getId(), account.getUserId());
        }

        super.onAuthenticationSuccess(request, response, authentication);
    }
}
