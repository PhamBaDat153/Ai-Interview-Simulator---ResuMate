package resumate.source.Controller;

import resumate.source.Configuration.Audited;
import resumate.source.Model.AuditAction;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import resumate.source.DTO.RegisterRequest;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.AccountTokenType;
import resumate.source.Model.TooManyRequestsException;
import resumate.source.Service.AccountService;
import resumate.source.Service.AuditTrail;
import resumate.source.Service.GoogleAccountService;
import resumate.source.Service.UsageLimits;

/**
 * Đăng nhập, đăng ký và các trang mở từ liên kết trong email. Việc kiểm tra mật khẩu và đăng nhập Google do Spring Security xử lý.
 */
@Controller
public class AccountPageController {

    private static final String LOCKED = "Tài khoản đã bị khóa. Hãy liên hệ quản trị viên.";

    private final AccountService accountService;
    private final UsageLimits limits;
    private final boolean googleEnabled;

    public AccountPageController(AccountService accountService,
                                 UsageLimits limits,
                                 @Value("${resumate.google.client-id:}") String googleClientId) {
        this.accountService = accountService;
        this.limits = limits;
        this.googleEnabled = !googleClientId.isBlank();
    }

    @ModelAttribute("googleEnabled")
    public boolean googleEnabled() {
        return googleEnabled;
    }

    @GetMapping("/login")
    public String loginPage(@RequestParam(required = false) String error,
                            @RequestParam(required = false) String locked,
                            @RequestParam(required = false) String google,
                            Model model) {

        if (AccountPrincipal.current().isPresent()) {
            return "redirect:/profile";
        }

        if (error != null) {
            model.addAttribute("error", "Email hoặc mật khẩu không đúng");
        } else if (locked != null) {
            model.addAttribute("error", LOCKED);
        } else if (google != null) {
            model.addAttribute("error", switch (google) {
                case GoogleAccountService.EMAIL_TAKEN ->
                        "Email này đã liên kết với một tài khoản Google khác.";
                case GoogleAccountService.EMAIL_UNVERIFIED -> "Tài khoản Google này chưa xác minh email.";
                case GoogleAccountService.ACCOUNT_LOCKED -> LOCKED;
                default -> "Đăng nhập bằng Google không thành công. Vui lòng thử lại.";
            });
        }

        return "login";
    }

    @GetMapping("/register")
    public String registerPage(Model model) {

        if (AccountPrincipal.current().isPresent()) {
            return "redirect:/profile";
        }

        model.addAttribute("form", new RegisterRequest());
        return "register";
    }

    @Audited(AuditAction.REGISTER)
    @PostMapping("/register")
    public String register(@ModelAttribute("form") RegisterRequest form, HttpServletRequest request, Model model) {
        try {
            limits.register(request.getRemoteAddr());
            AuditTrail.actor(accountService.register(form));
            return "redirect:/check-email";
        } catch (IllegalArgumentException | TooManyRequestsException exception) {
            model.addAttribute("error", exception.getMessage());
            return "register";
        }
    }

    // ===================== Gửi liên kết qua email =====================

    /**
     * Thông báo giống nhau dù email có tồn tại hay không.
     */
    @GetMapping("/check-email")
    public String checkEmailPage() {
        return "checkEmail";
    }

    @GetMapping("/resend-verification")
    public String resendVerificationPage(Model model) {
        return emailForm(model, "Gửi lại email xác nhận",
                "Nhập email bạn đã đăng ký để nhận liên kết xác nhận mới.", "/resend-verification");
    }

    @Audited(AuditAction.RESEND_VERIFICATION)
    @PostMapping("/resend-verification")
    public String resendVerification(@RequestParam String email) {
        AuditTrail.detail(email);
        accountService.resendVerification(email);
        return "redirect:/check-email";
    }

    @GetMapping("/forgot-password")
    public String forgotPasswordPage(Model model) {
        return emailForm(model, "Quên mật khẩu",
                "Nhập email của tài khoản để nhận liên kết đặt lại mật khẩu.", "/forgot-password");
    }

    @Audited(AuditAction.FORGOT_PASSWORD)
    @PostMapping("/forgot-password")
    public String forgotPassword(@RequestParam String email) {
        AuditTrail.detail(email);
        accountService.requestPasswordReset(email);
        return "redirect:/check-email";
    }

    private String emailForm(Model model, String title, String text, String action) {
        model.addAttribute("title", title);
        model.addAttribute("text", text);
        model.addAttribute("action", action);
        return "emailForm";
    }

    // ===================== Mở liên kết trong email =====================
    // Mở trang chưa thay đổi gì, phải bấm nút: nhiều hộp thư tự mở liên kết trước để quét virus.

    @GetMapping("/verify-email")
    public String verifyEmailPage(@RequestParam(required = false) String token, Model model) {
        return confirmPage(model, token, AccountTokenType.VERIFY_EMAIL, "Xác nhận email",
                "Bấm nút bên dưới để hoàn tất đăng ký.");
    }

    @Audited(AuditAction.VERIFY_EMAIL)
    @PostMapping("/verify-email")
    public String verifyEmail(@RequestParam String token) {
        try {
            AuditTrail.actor(accountService.verifyEmail(token));
            return "redirect:/login?verified";
        } catch (IllegalArgumentException exception) {
            return "invalidLink";
        }
    }

    @GetMapping("/confirm-password")
    public String confirmPasswordPage(@RequestParam(required = false) String token, Model model) {
        return confirmPage(model, token, AccountTokenType.CHANGE_PASSWORD, "Xác nhận đổi mật khẩu",
                "Sau khi xác nhận, bạn cần đăng nhập lại bằng mật khẩu mới trên mọi thiết bị.");
    }

    @Audited(AuditAction.CONFIRM_PASSWORD_CHANGE)
    @PostMapping("/confirm-password")
    public String confirmPassword(@RequestParam String token) {
        try {
            AuditTrail.actor(accountService.confirmPasswordChange(token));
            return "redirect:/login?passwordChanged";
        } catch (IllegalArgumentException exception) {
            return "invalidLink";
        }
    }

    private String confirmPage(Model model, String token, AccountTokenType type, String title, String text) {
        if (!accountService.isUsable(token, type)) {
            return "invalidLink";
        }

        model.addAttribute("title", title);
        model.addAttribute("text", text);
        model.addAttribute("action", type.getPath());
        model.addAttribute("token", token);
        return "confirmLink";
    }

    @GetMapping("/reset-password")
    public String resetPasswordPage(@RequestParam(required = false) String token, Model model) {
        if (!accountService.isUsable(token, AccountTokenType.RESET_PASSWORD)) {
            return "invalidLink";
        }

        model.addAttribute("token", token);
        return "resetPassword";
    }

    @Audited(AuditAction.RESET_PASSWORD)
    @PostMapping("/reset-password")
    public String resetPassword(@RequestParam String token,
                                @RequestParam String password,
                                @RequestParam String confirmPassword,
                                Model model) {
        try {
            AuditTrail.actor(accountService.resetPassword(token, password, confirmPassword));
            return "redirect:/login?passwordChanged";
        } catch (IllegalArgumentException exception) {
            model.addAttribute("error", exception.getMessage());
            return resetPasswordPage(token, model);
        }
    }
}
