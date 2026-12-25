package resumate.source.Controller;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import resumate.source.Configuration.Audited;
import resumate.source.DTO.AdminUserItem;
import resumate.source.DTO.AuditFilter;
import resumate.source.DTO.AuditItem;
import resumate.source.DTO.Period;
import resumate.source.DTO.UserFilter;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.AuditAction;
import resumate.source.Service.AdminService;
import resumate.source.Service.AdminStatsService;
import resumate.source.Service.SystemHealthService;
import resumate.source.Service.AuditService;
import resumate.source.Service.AuditTrail;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * Trang quản trị. SecurityConfiguration chỉ cho quyền ADMIN vào /admin.
 */
@Controller
@RequestMapping("/admin")
public class AdminPageController {

    private final AdminService adminService;
    private final AuditService auditService;
    private final AdminStatsService stats;
    private final SystemHealthService health;

    public AdminPageController(AdminService adminService, AuditService auditService,
                               AdminStatsService stats, SystemHealthService health) {
        this.adminService = adminService;
        this.auditService = auditService;
        this.stats = stats;
        this.health = health;
    }

    @GetMapping
    public String overviewPage(@RequestParam(required = false) Integer days, Model model) {
        Period period = Period.of(days);
        model.addAttribute("days", period.days());
        model.addAttribute("alerts", health.alerts());
        model.addAttribute("stats", stats.overview(period));
        model.addAttribute("latest", auditService.latest());
        return "admin/overview";
    }

    // ===================== Người dùng =====================

    @GetMapping("/users")
    public String usersPage(@RequestParam(defaultValue = "") String text,
                            @RequestParam(defaultValue = "ALL") UserFilter filter,
                            @RequestParam(defaultValue = "0") int page,
                            Model model) {
        model.addAttribute("text", text);
        model.addAttribute("filter", filter);
        model.addAttribute("filters", UserFilter.values());
        model.addAttribute("users", adminService.search(text, filter, page));
        model.addAttribute("signUps", stats.signUps());
        return "admin/users";
    }

    @Audited(AuditAction.ADMIN_VIEW_USER)
    @GetMapping("/users/{id}")
    public String userPage(@PathVariable Long id, Model model, RedirectAttributes redirect) {
        AdminUserItem user;

        try {
            user = adminService.find(id);
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
            return "redirect:/admin/users";
        }

        AuditTrail.detail(user.email());
        model.addAttribute("user", user);
        model.addAttribute("self", id.equals(adminId()));
        model.addAttribute("interviewCount", adminService.countInterviews(id));
        model.addAttribute("evaluationCount", adminService.countEvaluations(id));
        List<AuditItem> latest = auditService.latestOf(id);
        model.addAttribute("latest", latest);
        // Đăng nhập thất bại có thể do người khác thử.
        model.addAttribute("lastActive", latest.stream().filter(AuditItem::success).findFirst()
                .map(AuditItem::dateTimeText).orElse(null));
        model.addAttribute("aiUses", adminService.countAiUses(id));
        model.addAttribute("auditUrl", new AuditFilter(user.email(), null, null, null, null).url());
        return "admin/user";
    }

    @Audited(AuditAction.ADMIN_LOCK_USER)
    @PostMapping("/users/{id}/lock")
    public String lock(@PathVariable Long id, ListState list, RedirectAttributes redirect) {
        return change(id, list, redirect, "Đã khóa tài khoản", userId -> adminService.setLocked(adminId(), userId, true));
    }

    @Audited(AuditAction.ADMIN_UNLOCK_USER)
    @PostMapping("/users/{id}/unlock")
    public String unlock(@PathVariable Long id, ListState list, RedirectAttributes redirect) {
        return change(id, list, redirect, "Đã mở khóa tài khoản", userId -> adminService.setLocked(adminId(), userId, false));
    }

    @Audited(AuditAction.ADMIN_GRANT)
    @PostMapping("/users/{id}/grant-admin")
    public String grantAdmin(@PathVariable Long id, ListState list, RedirectAttributes redirect) {
        return change(id, list, redirect, "Đã cấp quyền quản trị", userId -> adminService.setAdmin(adminId(), userId, true));
    }

    @Audited(AuditAction.ADMIN_REVOKE)
    @PostMapping("/users/{id}/revoke-admin")
    public String revokeAdmin(@PathVariable Long id, ListState list, RedirectAttributes redirect) {
        return change(id, list, redirect, "Đã gỡ quyền quản trị", userId -> adminService.setAdmin(adminId(), userId, false));
    }

    @Audited(AuditAction.ADMIN_END_SESSIONS)
    @PostMapping("/users/{id}/end-sessions")
    public String endSessions(@PathVariable Long id, RedirectAttributes redirect) {
        return change(id, null, redirect, "Đã đăng xuất khỏi mọi thiết bị:", adminService::endSessions);
    }

    @Audited(AuditAction.ADMIN_RESEND_VERIFICATION)
    @PostMapping("/users/{id}/resend-verification")
    public String resendVerification(@PathVariable Long id, RedirectAttributes redirect) {
        return change(id, null, redirect, "Đã yêu cầu gửi lại email xác nhận tới", adminService::resendVerification);
    }

    @Audited(AuditAction.ADMIN_DELETE_USER)
    @PostMapping("/users/{id}/delete")
    public String delete(@PathVariable Long id, RedirectAttributes redirect) {
        change(id, null, redirect, "Đã xóa tài khoản", userId -> adminService.delete(adminId(), userId));
        return redirect.getFlashAttributes().containsKey("error")
                ? "redirect:/admin/users/" + id
                : "redirect:/admin/users";
    }

    private String change(Long id, ListState list, RedirectAttributes redirect, String notice, Consumer<Long> action) {
        try {
            String email = adminService.find(id).email();
            AuditTrail.detail(email);
            action.accept(id);
            redirect.addFlashAttribute("notice", notice + " " + email);
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }

        if (list == null || list.filter() == null) {
            return "redirect:/admin/users/" + id;
        }

        redirect.addAttribute("text", list.text());
        redirect.addAttribute("filter", list.filter());
        redirect.addAttribute("page", list.page());
        return "redirect:/admin/users";
    }

    /**
     * Bộ lọc đang xem khi thao tác ngay trong danh sách; filter là null khi thao tác ở trang chi tiết.
     */
    record ListState(String text, UserFilter filter, Integer page) {
    }

    // ===================== Nhật ký =====================

    @GetMapping("/audit")
    public String auditPage(@RequestParam(required = false) String user,
                            @RequestParam(required = false) AuditAction action,
                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
                            @RequestParam(required = false) Integer hour,
                            @RequestParam(required = false) Integer minute,
                            @RequestParam(defaultValue = "0") int page,
                            Model model) {
        AuditFilter filter = new AuditFilter(user, action, day, hour, minute);
        model.addAttribute("filter", filter);
        model.addAttribute("actions", Arrays.stream(AuditAction.values()).filter(item -> !item.isRetired()).toList());
        model.addAttribute("audit", auditService.view(filter, page));
        return "admin/audit";
    }

    // Spring Security chỉ cho quản trị viên vào /admin.
    private Long adminId() {
        return AccountPrincipal.current().orElseThrow().getUserId();
    }
}
