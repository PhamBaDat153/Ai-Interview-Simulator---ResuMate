package resumate.source.Controller;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import resumate.source.Configuration.Audited;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.AuditAction;
import resumate.source.Service.CandidateCvService;
import resumate.source.Service.JobApplicationService;
import resumate.source.Service.PersonalDataService;
import resumate.source.Service.ProfileService;

/**
 * Phần tìm việc trong tài khoản: CV đã ẩn thông tin cá nhân và các việc đã ứng tuyển.
 */
@Controller
@RequestMapping("/candidate")
public class CandidatePageController {

    private final CandidateCvService cvService;
    private final JobApplicationService applicationService;
    private final ProfileService profileService;
    private final PersonalDataService personalData;

    public CandidatePageController(CandidateCvService cvService, JobApplicationService applicationService,
                                   ProfileService profileService, PersonalDataService personalData) {
        this.cvService = cvService;
        this.applicationService = applicationService;
        this.profileService = profileService;
        this.personalData = personalData;
    }

    @ModelAttribute("storageEnabled")
    public boolean storageEnabled() {
        return profileService.isStorageEnabled();
    }

    // ===================== CV tìm việc =====================

    @GetMapping("/cv")
    public String cvPage(@RequestParam(required = false) String uploadError, Model model) {
        if (uploadError != null) {
            model.addAttribute("error", "File tải lên vượt quá dung lượng cho phép (tối đa 5MB)");
        }

        return showCv(model);
    }

    @Audited(AuditAction.SAVE_CANDIDATE_CV)
    @PostMapping("/cv")
    public String saveCv(@RequestParam(required = false) String cvText,
                         @RequestParam(required = false) MultipartFile cvFile,
                         @RequestParam(defaultValue = "false") boolean useSavedCv,
                         @RequestParam(defaultValue = "false") boolean consent,
                         @RequestParam(defaultValue = "false") boolean researchConsent,
                         Model model, RedirectAttributes redirect) {
        try {
            cvService.save(userId(), useSavedCv ? null : cvText,
                    useSavedCv ? profileService.loadCurrentUserCv() : cvFile, consent, researchConsent);
            redirect.addFlashAttribute("notice", "Đã lưu CV tìm việc. Hãy xem lại nội dung bên dưới.");
            return "redirect:/candidate/cv";
        } catch (IllegalArgumentException | IllegalStateException exception) {
            // Hiện lại form với nội dung vừa nhập.
            model.addAttribute("error", exception.getMessage());
            model.addAttribute("cvText", cvText);
            model.addAttribute("editing", true);
            return showCv(model);
        }
    }

    @Audited(AuditAction.CHANGE_RESEARCH_CONSENT)
    @PostMapping("/cv/research-consent")
    public String changeResearchConsent(@RequestParam(defaultValue = "false") boolean researchConsent,
                                        RedirectAttributes redirect) {
        return change(redirect, "/candidate/cv",
                researchConsent ? "Cảm ơn bạn đã đồng ý đóng góp cho nghiên cứu" : "Đã rút lại đồng ý",
                () -> cvService.setResearchConsent(userId(), researchConsent));
    }

    @Audited(AuditAction.DELETE_CANDIDATE_CV)
    @PostMapping("/cv/delete")
    public String deleteCv(RedirectAttributes redirect) {
        return change(redirect, "/candidate/cv", "Đã xóa CV tìm việc", () -> cvService.delete(userId()));
    }

    private String showCv(Model model) {
        model.addAttribute("cv", cvService.find(userId()).orElse(null));
        model.addAttribute("keep", personalData.retention());
        return "candidateCv";
    }

    // ===================== Việc phù hợp và việc đã ứng tuyển =====================

    @GetMapping("/recommend")
    public String recommend() {
        return "redirect:/jobs/recommend";
    }

    @GetMapping("/applications")
    public String applicationsPage(Model model) {
        model.addAttribute("applications", applicationService.ofCandidate(userId()));
        return "applications";
    }

    @Audited(AuditAction.WITHDRAW_APPLICATION)
    @PostMapping("/applications/{id}/withdraw")
    public String withdraw(@PathVariable Long id, RedirectAttributes redirect) {
        return change(redirect, "/candidate/applications",
                "Đã rút hồ sơ. Nhà tuyển dụng không còn xem được CV của bạn.",
                () -> applicationService.withdraw(userId(), id));
    }

    private static String change(RedirectAttributes redirect, String page, String notice, Runnable action) {
        try {
            action.run();
            redirect.addFlashAttribute("notice", notice);
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }

        return "redirect:" + page;
    }

    // Spring Security đã chặn khách ở /candidate.
    private static Long userId() {
        return AccountPrincipal.current().orElseThrow().getUserId();
    }
}
