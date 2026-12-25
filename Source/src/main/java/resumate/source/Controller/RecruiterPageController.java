package resumate.source.Controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
import resumate.source.DTO.ApiError;
import resumate.source.DTO.ApplicantItem;
import resumate.source.DTO.CompanyForm;
import resumate.source.DTO.CompanyView;
import resumate.source.DTO.JobForm;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.ApplicationStatus;
import resumate.source.Model.AuditAction;
import resumate.source.Model.EmploymentType;
import resumate.source.Model.InterviewLanguage;
import resumate.source.Model.InterviewLevel;
import resumate.source.Model.JobStatus;
import resumate.source.Model.TooManyRequestsException;
import resumate.source.Model.WorkMode;
import resumate.source.Service.AuditTrail;
import resumate.source.Service.CompanyService;
import resumate.source.Service.JobApplicationService;
import resumate.source.Service.JobStructureService;
import resumate.source.Service.PersonalDataService;
import resumate.source.Service.RecruiterJobService;
import resumate.source.Service.UsageLimits;
import resumate.source.Ultilities.VietnamTime;

import java.time.LocalDate;

/**
 * Khu vực nhà tuyển dụng: công ty, tin tuyển dụng và hồ sơ ứng tuyển.
 * Service kiểm tra tin và hồ sơ có thuộc công ty của người đang đăng nhập hay không.
 */
@Controller
@RequestMapping("/recruiter")
public class RecruiterPageController {

    private final CompanyService companyService;
    private final RecruiterJobService jobService;
    private final JobApplicationService applicationService;
    private final JobStructureService structureService;
    private final PersonalDataService personalData;
    private final UsageLimits limits;

    public RecruiterPageController(CompanyService companyService, RecruiterJobService jobService,
                                   JobApplicationService applicationService, JobStructureService structureService,
                                   PersonalDataService personalData, UsageLimits limits) {
        this.companyService = companyService;
        this.jobService = jobService;
        this.applicationService = applicationService;
        this.structureService = structureService;
        this.personalData = personalData;
        this.limits = limits;
    }

    @GetMapping
    public String home() {
        return "redirect:/recruiter/jobs";
    }

    // ===================== Công ty =====================

    @GetMapping("/company")
    public String companyPage(Model model) {
        CompanyView company = company();

        if (!model.containsAttribute("form")) {
            model.addAttribute("form", company == null ? new CompanyForm(null, null, null)
                    : new CompanyForm(company.name(), company.website(), company.description()));
        }

        model.addAttribute("company", company);
        return "recruiter/company";
    }

    @Audited(AuditAction.SAVE_COMPANY)
    @PostMapping("/company")
    public String saveCompany(CompanyForm form, RedirectAttributes redirect) {
        AuditTrail.detail(form.name());

        try {
            CompanyView company = companyService.save(userId(), form);
            redirect.addFlashAttribute("notice", company.approved() ? "Đã lưu thông tin công ty"
                    : "Đã lưu. Quản trị viên sẽ duyệt công ty trước khi bạn đăng tin.");
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
            redirect.addFlashAttribute("form", form);
        }

        return "redirect:/recruiter/company";
    }

    // ===================== Tin tuyển dụng =====================

    @GetMapping("/jobs")
    public String jobsPage(Model model) {
        CompanyView company = company();

        if (company == null) {
            return "redirect:/recruiter/company";
        }

        model.addAttribute("company", company);
        model.addAttribute("jobs", jobService.list(userId()));
        return "recruiter/jobs";
    }

    @GetMapping("/jobs/new")
    public String newJobPage(Model model, RedirectAttributes redirect) {
        CompanyView company = company();

        if (company == null || !company.approved()) {
            redirect.addFlashAttribute("error", "Công ty của bạn cần được duyệt trước khi tạo tin");
            return "redirect:/recruiter/company";
        }

        model.addAttribute("form", JobForm.withDefaults());
        return jobForm(null, model);
    }

    @GetMapping("/jobs/{id}/edit")
    public String editJobPage(@PathVariable Long id, Model model) {
        model.addAttribute("form", jobService.form(userId(), id));
        return jobForm(id, model);
    }

    @Audited(AuditAction.SAVE_JOB)
    @PostMapping("/jobs")
    public String createJob(@ModelAttribute("form") JobForm form, BindingResult binding,
                            @RequestParam(defaultValue = "false") boolean publish,
                            Model model, RedirectAttributes redirect) {
        return saveJob(null, form, binding, publish, model, redirect);
    }

    @Audited(AuditAction.SAVE_JOB)
    @PostMapping("/jobs/{id}")
    public String updateJob(@PathVariable Long id, @ModelAttribute("form") JobForm form, BindingResult binding,
                            @RequestParam(defaultValue = "false") boolean publish,
                            Model model, RedirectAttributes redirect) {
        return saveJob(id, form, binding, publish, model, redirect);
    }

    private String saveJob(Long id, JobForm form, BindingResult binding, boolean publish,
                           Model model, RedirectAttributes redirect) {
        Long savedId;

        try {
            if (binding.hasErrors()) {
                throw new IllegalArgumentException("Một số giá trị không hợp lệ. Vui lòng kiểm tra lại.");
            }

            savedId = jobService.save(userId(), id, form);
            AuditTrail.detail(savedId.toString());
        } catch (IllegalArgumentException | AiServiceException exception) {
            // Hiện lại form với những gì vừa nhập.
            model.addAttribute("error", exception.getMessage());
            return jobForm(id, model);
        }

        if (!publish) {
            redirect.addFlashAttribute("notice", "Đã lưu tin");
            return "redirect:/recruiter/jobs/" + savedId + "/edit";
        }

        try {
            redirect.addFlashAttribute("notice", publishNotice(jobService.publish(userId(), savedId)));
            return "redirect:/recruiter/jobs";
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", "Đã lưu nhưng chưa đăng được. " + exception.getMessage());
            return "redirect:/recruiter/jobs/" + savedId + "/edit";
        }
    }

    private String jobForm(Long id, Model model) {
        model.addAttribute("job", id == null ? null : jobService.detail(userId(), id));
        model.addAttribute("levels", InterviewLevel.values());
        model.addAttribute("employmentTypes", EmploymentType.values());
        model.addAttribute("workModes", WorkMode.values());
        model.addAttribute("languages", InterviewLanguage.values());
        model.addAttribute("minDate", LocalDate.now(VietnamTime.ZONE));
        model.addAttribute("maxDate", LocalDate.now(VietnamTime.ZONE).plusDays(RecruiterJobService.MAX_DAYS));
        return "recruiter/jobForm";
    }

    /**
     * AI tách yêu cầu từ mô tả công việc. Trả JSON để js/job-form.js điền vào form.
     */
    @PostMapping("/jobs/structure")
    public ResponseEntity<?> structure(@RequestParam(required = false) String title,
                                       @RequestParam(required = false) String description,
                                       HttpServletRequest request) {
        try {
            limits.useAi(request.getRemoteAddr());
            return ResponseEntity.ok(structureService.structure(title, description));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(new ApiError(exception.getMessage()));
        } catch (TooManyRequestsException exception) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(new ApiError(exception.getMessage()));
        } catch (IllegalStateException exception) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ApiError(exception.getMessage()));
        }
    }

    @Audited(AuditAction.PUBLISH_JOB)
    @PostMapping("/jobs/{id}/publish")
    public String publish(@PathVariable Long id, RedirectAttributes redirect) {
        try {
            redirect.addFlashAttribute("notice", publishNotice(jobService.publish(userId(), id)));
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }

        return "redirect:/recruiter/jobs";
    }

    private static String publishNotice(JobStatus status) {
        return status == JobStatus.PUBLISHED
                ? "Đã đăng tin. Tin sẽ có trong kết quả tìm kiếm sau ít giây."
                : "Đã gửi tin cho quản trị viên duyệt.";
    }

    @Audited(AuditAction.CLOSE_JOB)
    @PostMapping("/jobs/{id}/close")
    public String close(@PathVariable Long id, RedirectAttributes redirect) {
        return change(redirect, "Đã đóng tin", () -> jobService.close(userId(), id));
    }

    @Audited(AuditAction.DELETE_JOB)
    @PostMapping("/jobs/{id}/delete")
    public String delete(@PathVariable Long id, RedirectAttributes redirect) {
        return change(redirect, "Đã xóa tin", () -> jobService.delete(userId(), id));
    }

    private static String change(RedirectAttributes redirect, String notice, Runnable action) {
        try {
            action.run();
            redirect.addFlashAttribute("notice", notice);
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }

        return "redirect:/recruiter/jobs";
    }

    // ===================== Hồ sơ ứng tuyển =====================

    @Audited(AuditAction.VIEW_APPLICANTS)
    @GetMapping("/jobs/{id}/applicants")
    public String applicantsPage(@PathVariable Long id, Model model) {
        model.addAttribute("job", jobService.detail(userId(), id));
        model.addAttribute("applicants", applicationService.ofJob(userId(), id));
        return "recruiter/applicants";
    }

    @Audited(AuditAction.VIEW_APPLICANT)
    @GetMapping("/applications/{id}")
    public String applicantPage(@PathVariable Long id, Model model, RedirectAttributes redirect) {
        try {
            model.addAttribute("applicant", applicationService.applicant(userId(), id));
            model.addAttribute("keep", personalData.retention());
            return "recruiter/applicant";
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
            return "redirect:/recruiter/jobs";
        }
    }

    @Audited(AuditAction.DECIDE_APPLICATION)
    @PostMapping("/applications/{id}/status")
    public String decide(@PathVariable Long id, @RequestParam ApplicationStatus status, RedirectAttributes redirect) {
        try {
            ApplicantItem applicant = applicationService.decide(userId(), id, status);
            AuditTrail.detail(id + ": " + status.getLabel());
            redirect.addFlashAttribute("notice", "Đã chuyển hồ sơ sang: " + applicant.status().getLabel());
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }

        return "redirect:/recruiter/applications/" + id;
    }

    private CompanyView company() {
        return companyService.find(userId()).orElse(null);
    }

    // Spring Security đã chặn khách ở /recruiter.
    private static Long userId() {
        return AccountPrincipal.current().orElseThrow().getUserId();
    }
}
