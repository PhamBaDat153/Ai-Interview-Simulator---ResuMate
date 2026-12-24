package resumate.source.Controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import resumate.source.Configuration.Audited;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.AuditAction;
import resumate.source.Service.CandidateCvService;
import resumate.source.Service.JobRecommendService;
import resumate.source.Service.ProfileService;
import resumate.source.Service.UsageLimits;

/**
 * Gợi ý việc theo CV. Khách dùng được bằng cách dán hoặc tải CV lên; CV đó không được lưu.
 */
@Controller
@RequestMapping("/jobs/recommend")
public class JobRecommendPageController {

    private final JobRecommendService recommendService;
    private final CandidateCvService candidateCvService;
    private final ProfileService profileService;
    private final UsageLimits limits;

    public JobRecommendPageController(JobRecommendService recommendService, CandidateCvService candidateCvService,
                                      ProfileService profileService, UsageLimits limits) {
        this.recommendService = recommendService;
        this.candidateCvService = candidateCvService;
        this.profileService = profileService;
        this.limits = limits;
    }

    @GetMapping
    public String form(@RequestParam(required = false) String uploadError, Model model) {
        if (uploadError != null) {
            model.addAttribute("error", "File tải lên vượt quá dung lượng cho phép (tối đa 5MB)");
        }

        return page(model);
    }

    @Audited(AuditAction.RECOMMEND_JOBS)
    @PostMapping
    public String recommend(@RequestParam(required = false) String cvText,
                            @RequestParam(required = false) MultipartFile cvFile,
                            @RequestParam(defaultValue = "false") boolean useSavedCv,
                            @RequestParam(defaultValue = "false") boolean useCandidateCv,
                            HttpServletRequest request,
                            Model model) {
        try {
            limits.useAi(request.getRemoteAddr());
            String text = useCandidateCv ? candidateCv() : useSavedCv ? null : cvText;
            MultipartFile file = useSavedCv && !useCandidateCv ? profileService.loadCurrentUserCv() : cvFile;
            model.addAttribute("result", recommendService.recommend(text, file));
            return "jobRecommendResult";
        } catch (IllegalArgumentException | IllegalStateException exception) {
            model.addAttribute("error", exception.getMessage());
            return page(model);
        }
    }

    private String page(Model model) {
        model.addAttribute("candidateCv", AccountPrincipal.current()
                .flatMap(account -> candidateCvService.find(account.getUserId()))
                .orElse(null));
        return "jobRecommend";
    }

    private String candidateCv() {
        return AccountPrincipal.current()
                .flatMap(account -> candidateCvService.text(account.getUserId()))
                .orElseThrow(() -> new IllegalArgumentException("Bạn chưa lưu CV tìm việc"));
    }
}
