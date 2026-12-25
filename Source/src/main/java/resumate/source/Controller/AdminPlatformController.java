package resumate.source.Controller;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import resumate.source.Configuration.Audited;
import resumate.source.Model.AuditAction;
import resumate.source.Model.CompanyStatus;
import resumate.source.Model.JobStatus;
import resumate.source.Service.AuditTrail;
import resumate.source.Service.JobIndexService;
import resumate.source.Service.ModerationService;
import resumate.source.Service.SeedImportService;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.function.Supplier;

/**
 * Quản trị phần tuyển dụng: duyệt công ty, duyệt tin, chỉ mục tìm kiếm và dữ liệu mô phỏng.
 */
@Controller
@RequestMapping("/admin")
public class AdminPlatformController {

    private static final List<JobStatus> JOB_STATUSES =
            List.of(JobStatus.PENDING_REVIEW, JobStatus.PUBLISHED, JobStatus.REJECTED);

    private final ModerationService moderationService;
    private final JobIndexService indexService;
    private final SeedImportService seedService;

    public AdminPlatformController(ModerationService moderationService, JobIndexService indexService,
                                   SeedImportService seedService) {
        this.moderationService = moderationService;
        this.indexService = indexService;
        this.seedService = seedService;
    }

    // ===================== Công ty =====================

    @GetMapping("/companies")
    public String companiesPage(@RequestParam(defaultValue = "PENDING") CompanyStatus status,
                                @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("status", status);
        model.addAttribute("statuses", CompanyStatus.values());
        model.addAttribute("companies", moderationService.companies(status, page));
        return "admin/companies";
    }

    @Audited(AuditAction.ADMIN_APPROVE_COMPANY)
    @PostMapping("/companies/{id}/approve")
    public String approveCompany(@PathVariable Long id, @RequestParam long version, RedirectAttributes redirect) {
        return change(redirect, "/admin/companies", "Đã duyệt công ty ",
                () -> moderationService.approveCompany(id, version));
    }

    @Audited(AuditAction.ADMIN_REJECT_COMPANY)
    @PostMapping("/companies/{id}/reject")
    public String rejectCompany(@PathVariable Long id, @RequestParam(required = false) String reason,
                                RedirectAttributes redirect) {
        return change(redirect, "/admin/companies", "Đã từ chối công ty ",
                () -> moderationService.rejectCompany(id, reason));
    }

    // ===================== Tin tuyển dụng =====================

    @GetMapping("/jobs")
    public String jobsPage(@RequestParam(defaultValue = "PENDING_REVIEW") JobStatus status,
                           @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("status", status);
        model.addAttribute("statuses", JOB_STATUSES);
        model.addAttribute("jobs", moderationService.jobs(status, page));
        return "admin/jobs";
    }

    @Audited(AuditAction.ADMIN_APPROVE_JOB)
    @PostMapping("/jobs/{id}/approve")
    public String approveJob(@PathVariable Long id, @RequestParam long version, RedirectAttributes redirect) {
        return change(redirect, "/admin/jobs", "Đã duyệt tin ", () -> moderationService.approveJob(id, version));
    }

    @Audited(AuditAction.ADMIN_REJECT_JOB)
    @PostMapping("/jobs/{id}/reject")
    public String rejectJob(@PathVariable Long id, @RequestParam(required = false) String reason,
                            RedirectAttributes redirect) {
        return change(redirect, "/admin/jobs", "Đã từ chối tin ", () -> moderationService.rejectJob(id, reason));
    }

    // ===================== Chỉ mục và dữ liệu mô phỏng =====================

    @GetMapping("/index")
    public String indexPage(@RequestParam(required = false) String uploadError, Model model) {
        if (uploadError != null) {
            model.addAttribute("error", "File vượt quá dung lượng cho phép (tối đa 5MB)");
        }

        model.addAttribute("state", indexService.state());
        model.addAttribute("seedCount", seedService.count());
        return "admin/index";
    }

    @Audited(AuditAction.ADMIN_REBUILD_INDEX)
    @PostMapping("/index/rebuild")
    public String rebuildIndex(RedirectAttributes redirect) {
        return change(redirect, "/admin/index", "Đã dựng lại chỉ mục: ", () -> indexService.rebuild() + " tin");
    }

    @Audited(AuditAction.ADMIN_RETRY_INDEX)
    @PostMapping("/index/retry")
    public String retryIndex(RedirectAttributes redirect) {
        return change(redirect, "/admin/index", "Sẽ gửi lại ngay: ", () -> indexService.retryFailed() + " tin");
    }

    @Audited(AuditAction.ADMIN_IMPORT_SEED)
    @PostMapping("/seed/import")
    public String importSeed(@RequestParam(required = false) MultipartFile file,
                             @RequestParam(defaultValue = "false") boolean moveDates, RedirectAttributes redirect) {
        return change(redirect, "/admin/index", "Đã nạp dữ liệu mô phỏng: ", () -> {
            try (InputStream input = file == null || file.isEmpty() ? null : file.getInputStream()) {
                SeedImportService.Result result = seedService.load(input, moveDates);
                return "%d tin mới, %d tin cập nhật, %d tin còn hạn%s".formatted(
                        result.created(), result.updated(), result.active(),
                        result.indexed() ? "" : ". Dịch vụ ML chưa phản hồi nên chỉ mục sẽ được dựng lại sau");
            } catch (IOException exception) {
                throw new IllegalArgumentException("Không đọc được file", exception);
            }
        });
    }

    /**
     * action trả về tên của đối tượng vừa thay đổi, để ghi nhật ký và báo cho quản trị viên.
     */
    private static String change(RedirectAttributes redirect, String page, String notice, Supplier<String> action) {
        try {
            String detail = action.get();
            AuditTrail.detail(detail);
            redirect.addFlashAttribute("notice", notice + detail);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }

        return "redirect:" + page;
    }
}
