package resumate.source.Controller;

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
import resumate.source.Service.AccountService;
import resumate.source.Service.GoogleAccountService;

/**
 * Đăng nhập, đăng ký và các trang mở từ liên kết trong email. Việc kiểm tra mật khẩu và đăng nhập Google do Spring Security xử lý.
 */
@Controller
public class AccountPageController {

    private final AccountService accountService;
    private final boolean googleEnabled;

    public AccountPageController(AccountService accountService,
                                 @Value("${resumate.google.client-id:}") String googleClientId) {
        this.accountService = accountService;
        this.googleEnabled = !googleClientId.isBlank();
    }

    @ModelAttribute("googleEnabled")
    public boolean googleEnabled() {
        return googleEnabled;
    }

    @GetMapping("/login")
    public String loginPage(@RequestParam(required = false) String error,
                            @RequestParam(required = false) String google,
                            Model model) {

        if (AccountPrincipal.current().isPresent()) {
            return "redirect:/profile";
        }

        if (error != null) {
            model.addAttribute("error", "Email hoặc mật khẩu không đúng");
        } else if (google != null) {
            model.addAttribute("error", switch (google) {
                case GoogleAccountService.EMAIL_TAKEN ->
                        "Email này đã liên kết với một tài khoản Google khác.";
                case GoogleAccountService.EMAIL_UNVERIFIED -> "Tài khoản Google này chưa xác minh email.";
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

    @PostMapping("/register")
    public String register(@ModelAttribute("form") RegisterRequest form, Model model) {
        try {
            accountService.register(form);
            return "redirect:/check-email";
        } catch (IllegalArgumentException exception) {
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

    @PostMapping("/resend-verification")
    public String resendVerification(@RequestParam String email) {
        accountService.resendVerification(email);
        return "redirect:/check-email";
    }

    @GetMapping("/forgot-password")
    public String forgotPasswordPage(Model model) {
        return emailForm(model, "Quên mật khẩu",
                "Nhập email của tài khoản để nhận liên kết đặt lại mật khẩu.", "/forgot-password");
    }

    @PostMapping("/forgot-password")
    public String forgotPassword(@RequestParam String email) {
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

    @PostMapping("/verify-email")
    public String verifyEmail(@RequestParam String token) {
        try {
            accountService.verifyEmail(token);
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

    @PostMapping("/confirm-password")
    public String confirmPassword(@RequestParam String token) {
        try {
            accountService.confirmPasswordChange(token);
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

    @PostMapping("/reset-password")
    public String resetPassword(@RequestParam String token,
                                @RequestParam String password,
                                @RequestParam String confirmPassword,
                                Model model) {
        try {
            accountService.resetPassword(token, password, confirmPassword);
            return "redirect:/login?passwordChanged";
        } catch (IllegalArgumentException exception) {
            model.addAttribute("error", exception.getMessage());
            return resetPasswordPage(token, model);
        }
    }
}
