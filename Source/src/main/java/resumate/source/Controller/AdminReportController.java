package resumate.source.Controller;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import resumate.source.Configuration.Audited;
import resumate.source.DTO.BudgetForm;
import resumate.source.DTO.InterviewFilter;
import resumate.source.DTO.Period;
import resumate.source.DTO.SystemSettingsForm;
import resumate.source.Model.AuditAction;
import resumate.source.Model.InterviewLevel;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewStyle;
import resumate.source.Service.AdminStatsService;
import resumate.source.Service.AuditTrail;
import resumate.source.Service.FeedbackService;
import resumate.source.Service.PersonalDataService;
import resumate.source.Service.SettingsService;
import resumate.source.Service.SystemHealthService;

import java.time.Instant;
import java.util.function.Supplier;

/**
 * Trang số liệu, phản hồi và cài đặt của quản trị viên. SecurityConfiguration chỉ cho quyền ADMIN vào /admin.
 */
@Controller
@RequestMapping("/admin")
public class AdminReportController {

    private final AdminStatsService stats;
    private final SystemHealthService health;
    private final FeedbackService feedback;
    private final SettingsService settings;
    private final PersonalDataService personalData;

    public AdminReportController(AdminStatsService stats, SystemHealthService health, FeedbackService feedback,
                                 SettingsService settings, PersonalDataService personalData) {
        this.stats = stats;
        this.health = health;
        this.feedback = feedback;
        this.settings = settings;
        this.personalData = personalData;
    }

    // ===================== AI và chi phí =====================

    @GetMapping("/ai")
    public String aiPage(@RequestParam(required = false) Integer days, Model model) {
        Period period = Period.of(days);
        model.addAttribute("days", period.days());
        model.addAttribute("stats", stats.ai(period));
        model.addAttribute("budget", stats.budget(Instant.now()).kpi());
        model.addAttribute("form", settings.budget());
        return "admin/ai";
    }

    @Audited(AuditAction.ADMIN_SAVE_SETTINGS)
    @PostMapping("/ai/budget")
    public String saveBudget(@ModelAttribute("form") BudgetForm form, BindingResult binding, RedirectAttributes redirect) {
        save(binding, redirect, () -> settings.saveBudget(form));
        return "redirect:/admin/ai";
    }

    // ===================== Buổi tập =====================

    @GetMapping("/interviews")
    public String interviewsPage(@RequestParam(required = false) Integer days,
                                 @RequestParam(required = false) InterviewStyle style,
                                 @RequestParam(required = false) InterviewMode mode,
                                 @RequestParam(required = false) InterviewLevel level,
                                 Model model) {
        Period period = Period.of(days);
        InterviewFilter filter = new InterviewFilter(style, mode, level);
        model.addAttribute("days", period.days());
        model.addAttribute("choices", Period.CHOICES);
        model.addAttribute("filter", filter);
        model.addAttribute("styles", InterviewStyle.values());
        model.addAttribute("modes", InterviewMode.values());
        model.addAttribute("levels", InterviewLevel.values());
        model.addAttribute("stats", stats.interviews(period, filter));
        return "admin/interviews";
    }

    // ===================== Phản hồi =====================

    @GetMapping("/feedback")
    public String feedbackPage(@RequestParam(required = false) Integer days,
                               @RequestParam(defaultValue = "false") boolean handled,
                               @RequestParam(defaultValue = "0") int page,
                               Model model) {
        Period period = Period.of(days);
        model.addAttribute("days", period.days());
        model.addAttribute("handled", handled);
        model.addAttribute("shares", stats.feedback(period));
        model.addAttribute("items", feedback.list(handled, page));
        return "admin/feedback";
    }

    @Audited(AuditAction.ADMIN_HANDLE_FEEDBACK)
    @PostMapping("/feedback/{id}")
    public String handleFeedback(@PathVariable Long id, @RequestParam boolean handled,
                                 @RequestParam(required = false) String note, RedirectAttributes redirect) {
        try {
            feedback.handle(id, handled, note);
            redirect.addFlashAttribute("notice", handled ? "Đã đánh dấu là xử lý xong" : "Đã chuyển lại thành chưa xử lý");
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }

        return "redirect:/admin/feedback" + (handled ? "" : "?handled=true");
    }

    // ===================== Hệ thống =====================

    @GetMapping("/system")
    public String systemPage(Model model) {
        model.addAttribute("services", health.services());
        model.addAttribute("form", settings.system());
        model.addAttribute("logins", stats.failedLogins());
        model.addAttribute("keep", personalData.retention());
        return "admin/system";
    }

    @Audited(AuditAction.ADMIN_SAVE_SETTINGS)
    @PostMapping("/system/settings")
    public String saveSystem(@ModelAttribute("form") SystemSettingsForm form, BindingResult binding, RedirectAttributes redirect) {
        save(binding, redirect, () -> settings.saveSystem(form));
        return "redirect:/admin/system";
    }

    /**
     * Nhật ký giữ lại giá trị cũ và mới của từng cài đặt.
     */
    private static void save(BindingResult binding, RedirectAttributes redirect, Supplier<String> action) {
        if (binding.hasErrors()) {
            redirect.addFlashAttribute("error", "Có giá trị không phải là số hợp lệ. Vui lòng kiểm tra lại.");
            return;
        }

        try {
            String changes = action.get();
            AuditTrail.detail(changes.isEmpty() ? "Không có gì thay đổi" : changes);
            redirect.addFlashAttribute("notice", changes.isEmpty() ? "Không có gì thay đổi" : "Đã lưu cài đặt, có hiệu lực ngay");
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }
    }
}
