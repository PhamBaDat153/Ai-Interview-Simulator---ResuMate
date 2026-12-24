package resumate.source.Controller;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import resumate.source.Configuration.Audited;
import resumate.source.Model.AuditAction;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import resumate.source.DTO.ProfileRequest;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.StoredFile;
import resumate.source.Model.UserAccount;
import resumate.source.Service.AccountService;
import resumate.source.Service.AuditTrail;
import resumate.source.Service.PersonalDataService;
import resumate.source.Service.ProfileService;
import resumate.source.Ultilities.VietnamTime;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Trang tài khoản: thông tin cá nhân, ảnh đại diện, CV mặc định và đổi mật khẩu.
 */
@Controller
@RequestMapping("/profile")
public class ProfilePageController {

    private final ProfileService profileService;
    private final AccountService accountService;
    private final PersonalDataService personalData;

    public ProfilePageController(ProfileService profileService, AccountService accountService,
                                 PersonalDataService personalData) {
        this.profileService = profileService;
        this.accountService = accountService;
        this.personalData = personalData;
    }

    @ModelAttribute("storageEnabled")
    public boolean storageEnabled() {
        return profileService.isStorageEnabled();
    }

    @GetMapping
    public String profilePage(@RequestParam(required = false) String uploadError,
                              @ModelAttribute("account") UserAccount account,
                              Model model) {
        if (uploadError != null) {
            model.addAttribute("error", "File tải lên quá lớn (ảnh tối đa 2MB, CV tối đa 5MB)");
        }

        if (!model.containsAttribute("form")) {
            model.addAttribute("form", new ProfileRequest(
                    account.getDisplayName(), account.getPhone(), account.getDesiredPosition()));
        }

        model.addAttribute("cvUploadedText",
                account.getCvUploadedAt() == null ? null : VietnamTime.format(account.getCvUploadedAt()));
        model.addAttribute("keep", personalData.retention());
        return "profile";
    }

    @Audited(AuditAction.UPDATE_PROFILE)
    @PostMapping
    public String update(@ModelAttribute("form") ProfileRequest form, RedirectAttributes redirect) {
        // Có lỗi thì giữ lại những gì người dùng vừa nhập.
        redirect.addFlashAttribute("form", form);
        return save(redirect, "Đã lưu thông tin", () -> {
            profileService.update(userId(), form);
            redirect.getFlashAttributes().remove("form");
        });
    }

    @Audited(AuditAction.UPDATE_AVATAR)
    @PostMapping("/avatar")
    public String updateAvatar(@RequestParam MultipartFile file, RedirectAttributes redirect) {
        return save(redirect, "Đã đổi ảnh đại diện", () -> profileService.updateAvatar(userId(), file));
    }

    @Audited(AuditAction.DELETE_AVATAR)
    @PostMapping("/avatar/delete")
    public String removeAvatar(RedirectAttributes redirect) {
        return save(redirect, "Đã xóa ảnh đại diện", () -> profileService.removeAvatar(userId()));
    }

    @Audited(AuditAction.UPDATE_CV)
    @PostMapping("/cv")
    public String updateCv(@RequestParam MultipartFile file, RedirectAttributes redirect) {
        return save(redirect, "Đã lưu CV mặc định", () -> {
            AuditTrail.detail(file.getOriginalFilename());
            profileService.updateCv(userId(), file);
        });
    }

    @Audited(AuditAction.DELETE_CV)
    @PostMapping("/cv/delete")
    public String removeCv(RedirectAttributes redirect) {
        return save(redirect, "Đã xóa CV mặc định", () -> profileService.removeCv(userId()));
    }

    @Audited(AuditAction.DOWNLOAD_CV)
    @GetMapping("/cv")
    public Object downloadCv(RedirectAttributes redirect) {
        try {
            StoredFile file = profileService.loadCv(userId());
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .body(file.content());
        } catch (IllegalArgumentException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
            return "redirect:/profile";
        }
    }

    /**
     * PDF do trình duyệt tự hiển thị; trình duyệt không mở được Word nên chỉ hiện phần chữ.
     */
    @Audited(AuditAction.PREVIEW_CV)
    @GetMapping("/cv/preview")
    public Object previewCv(Model model) {
        try {
            StoredFile file = profileService.loadCv(userId());

            if (file.fileName().toLowerCase(Locale.ROOT).endsWith(".pdf")) {
                return ResponseEntity.ok()
                        .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                                .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                        .contentType(MediaType.APPLICATION_PDF)
                        .body(file.content());
            }

            model.addAttribute("text", profileService.readText(file));
        } catch (IllegalArgumentException | IllegalStateException exception) {
            model.addAttribute("error", exception.getMessage());
        }

        return "cvPreview";
    }

    /**
     * Xóa mọi CV, hồ sơ ứng tuyển và lịch sử. Tài khoản và công ty (nếu có) vẫn còn.
     */
    @Audited(AuditAction.DELETE_MY_DATA)
    @PostMapping("/data/delete")
    public String deleteData(RedirectAttributes redirect) {
        return save(redirect, "Đã xóa CV, hồ sơ ứng tuyển và lịch sử của bạn", () -> {
            personalData.deleteCandidateData(userId());
            profileService.removeCv(userId());
        });
    }

    /**
     * Xóa hẳn tài khoản. Phải gõ lại email để không bấm nhầm.
     */
    @Audited(AuditAction.DELETE_ACCOUNT)
    @PostMapping("/delete")
    public String deleteAccount(@RequestParam String email, @ModelAttribute("account") UserAccount account,
                                HttpServletRequest request, RedirectAttributes redirect) throws ServletException {
        if (account.isAdmin()) {
            redirect.addFlashAttribute("error", "Cần một quản trị viên khác gỡ quyền quản trị của bạn trước");
            return "redirect:/profile";
        }

        if (!account.getEmail().equalsIgnoreCase(email.trim())) {
            redirect.addFlashAttribute("error", "Email chưa đúng nên tài khoản chưa bị xóa");
            return "redirect:/profile";
        }

        personalData.deleteAccount(account);
        AuditTrail.actor(account);
        request.logout();
        return "redirect:/login?deleted";
    }

    @GetMapping("/password")
    public String passwordPage() {
        return "password";
    }

    @Audited(AuditAction.REQUEST_PASSWORD_CHANGE)
    @PostMapping("/password")
    public String changePassword(@RequestParam String currentPassword,
                                 @RequestParam String password,
                                 @RequestParam String confirmPassword,
                                 RedirectAttributes redirect) {
        try {
            accountService.requestPasswordChange(userId(), currentPassword, password, confirmPassword);
            redirect.addFlashAttribute("notice",
                    "Đã gửi email xác nhận. Mật khẩu mới có hiệu lực sau khi bạn bấm liên kết trong email (trong 30 phút).");
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }

        return "redirect:/profile/password";
    }

    private String save(RedirectAttributes redirect, String notice, Runnable action) {
        try {
            action.run();
            redirect.addFlashAttribute("notice", notice);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }

        return "redirect:/profile";
    }

    // Spring Security đã chặn khách ở /profile.
    private Long userId() {
        return AccountPrincipal.current().orElseThrow().getUserId();
    }
}
