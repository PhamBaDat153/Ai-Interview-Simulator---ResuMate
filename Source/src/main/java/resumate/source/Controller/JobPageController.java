package resumate.source.Controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import resumate.source.Configuration.Audited;
import resumate.source.DTO.JobSearchFilter;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.AuditAction;
import resumate.source.Model.InterviewLevel;
import resumate.source.Service.CandidateCvService;
import resumate.source.Service.JobApplicationService;
import resumate.source.Service.JobBrowseService;
import resumate.source.Service.PersonalDataService;
import resumate.source.Service.UsageLimits;

/**
 * Tìm việc, xem tin và ứng tuyển.
 */
@Controller
@RequestMapping("/jobs")
public class JobPageController {

    private final JobBrowseService browseService;
    private final JobApplicationService applicationService;
    private final CandidateCvService candidateCvService;
    private final PersonalDataService personalData;
    private final UsageLimits limits;

    public JobPageController(JobBrowseService browseService, JobApplicationService applicationService,
                             CandidateCvService candidateCvService, PersonalDataService personalData,
                             UsageLimits limits) {
        this.browseService = browseService;
        this.applicationService = applicationService;
        this.candidateCvService = candidateCvService;
        this.personalData = personalData;
        this.limits = limits;
    }

    /**
     * @param salary lương mong muốn, triệu đồng mỗi tháng
     */
    @GetMapping
    public String jobsPage(@RequestParam(defaultValue = "") String text,
                           @RequestParam(required = false) String location,
                           @RequestParam(required = false) InterviewLevel level,
                           @RequestParam(required = false) Integer salary,
                           @RequestParam(defaultValue = "0") int page,
                           HttpServletRequest request,
                           Model model) {
        if (!text.isBlank()) {
            limits.search(request.getRemoteAddr());
        }

        JobSearchFilter filter = new JobSearchFilter(location, level, salary == null ? null : salary * 1_000_000L);
        model.addAttribute("text", text);
        model.addAttribute("filter", filter);
        model.addAttribute("salary", salary);
        model.addAttribute("locations", browseService.locations());
        model.addAttribute("levels", InterviewLevel.values());
        model.addAttribute("result", browseService.search(text, filter, page));
        return "jobs";
    }

    @GetMapping("/{id:\\d+}")
    public String jobPage(@PathVariable Long id, Model model) {
        Long userId = AccountPrincipal.current().map(AccountPrincipal::getUserId).orElse(null);
        model.addAttribute("job", browseService.detail(id, userId));

        if (userId != null) {
            model.addAttribute("keep", personalData.retention());
            model.addAttribute("hasCv", candidateCvService.find(userId).isPresent());
            model.addAttribute("applicationStatus", applicationService.status(userId, id).orElse(null));
        }

        return "job";
    }

    /**
     * Khách bấm "Đăng nhập để ứng tuyển": Spring Security mở trang đăng nhập rồi quay lại đây.
     */
    @GetMapping("/{id:\\d+}/apply")
    public String applyPage(@PathVariable Long id) {
        return "redirect:/jobs/" + id;
    }

    @Audited(AuditAction.APPLY_JOB)
    @PostMapping("/{id:\\d+}/apply")
    public String apply(@PathVariable Long id, @RequestParam(defaultValue = "false") boolean consent,
                        RedirectAttributes redirect) {
        try {
            applicationService.apply(AccountPrincipal.current().orElseThrow().getUserId(), id, consent);
            redirect.addFlashAttribute("notice", "Đã gửi hồ sơ. Theo dõi kết quả trong mục Việc đã ứng tuyển.");
        } catch (DataIntegrityViolationException exception) {
            // Bấm hai lần: yêu cầu kia đã gửi hồ sơ xong.
            redirect.addFlashAttribute("notice", "Đã gửi hồ sơ. Theo dõi kết quả trong mục Việc đã ứng tuyển.");
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }

        return "redirect:/jobs/" + id;
    }
}
