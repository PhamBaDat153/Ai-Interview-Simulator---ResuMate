package resumate.source.Controller;

import resumate.source.Configuration.Audited;
import resumate.source.Model.AuditAction;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.ui.Model;
import resumate.source.DTO.EvaluationRequest;
import resumate.source.DTO.EvaluationResponse;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Service.EvaluateService;
import resumate.source.Service.HistoryService;
import resumate.source.Service.JobBrowseService;
import resumate.source.Service.ProfileService;
import resumate.source.Service.UsageLimits;

@Controller
public class CvEvaluationPageController {
    private final EvaluateService evaluateService;
    private final HistoryService historyService;
    private final ProfileService profileService;
    private final JobBrowseService jobBrowseService;
    private final UsageLimits limits;

    public CvEvaluationPageController(EvaluateService evaluateService, HistoryService historyService,
                                      ProfileService profileService, JobBrowseService jobBrowseService,
                                      UsageLimits limits) {
        this.evaluateService = evaluateService;
        this.historyService = historyService;
        this.profileService = profileService;
        this.jobBrowseService = jobBrowseService;
        this.limits = limits;
    }

    /**
     * @param job mã tin tuyển dụng, để điền sẵn mô tả công việc
     */
    @GetMapping("/cv-evaluation")
    public String cvEvaluationPage(@RequestParam(required = false) String uploadError,
                                   @RequestParam(required = false) Long job, Model model) {
        if (job != null) {
            model.addAttribute("jdText", jobBrowseService.detail(job, null).asText());
        }

        if (uploadError != null) {
            model.addAttribute("error",
                    "File tải lên vượt quá dung lượng cho phép (tối đa 5MB mỗi file)");
        }

        return "cvEvaluation";
    }

    @Audited(AuditAction.EVALUATE_CV)
    @PostMapping("/cv-evaluation")
    public String evaluate(EvaluationRequest request, Model model, HttpServletRequest httpRequest) {
        try {
            limits.useAi(httpRequest.getRemoteAddr());

            if (request.isUseSavedCv()) {
                request.setCvText(null);
                request.setCvFile(profileService.loadCurrentUserCv());
            }

            EvaluationResponse result = evaluateService.evaluate(request);
            AccountPrincipal.current().ifPresent(account ->
                    historyService.saveEvaluation(account.getUserId(), request, result));
            model.addAttribute("result", result);
            return "evaluationResult";
        } catch (IllegalArgumentException | IllegalStateException exception) {
            model.addAttribute("error", exception.getMessage());
            return "cvEvaluation";
        }
    }

}
