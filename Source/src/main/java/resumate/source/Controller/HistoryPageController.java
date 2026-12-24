package resumate.source.Controller;

import resumate.source.Configuration.Audited;
import resumate.source.Model.AuditAction;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.CvEvaluationRecord;
import resumate.source.Service.HistoryService;
import resumate.source.Service.ProfileService;
import resumate.source.Ultilities.VietnamTime;

/**
 * Lịch sử trong trang tài khoản. Báo cáo phỏng vấn cũ mở bằng trang /interview/live/{id}/report.
 */
@Controller
@RequestMapping("/profile/history")
public class HistoryPageController {

    private final HistoryService historyService;
    private final ProfileService profileService;

    public HistoryPageController(HistoryService historyService, ProfileService profileService) {
        this.historyService = historyService;
        this.profileService = profileService;
    }

    @GetMapping
    public String historyPage(Model model) {
        model.addAttribute("interviews", historyService.interviews(userId()));
        model.addAttribute("evaluations", historyService.evaluations(userId()));
        model.addAttribute("storageEnabled", profileService.isStorageEnabled());
        return "history";
    }

    @Audited(AuditAction.VIEW_EVALUATION)
    @GetMapping("/cv/{id}")
    public String evaluation(@PathVariable String id, Model model) {
        CvEvaluationRecord record = historyService.findEvaluation(id, userId()).orElse(null);

        if (record == null) {
            return "redirect:/profile/history";
        }

        model.addAttribute("result", historyService.readResult(record));
        model.addAttribute("subtitle", record.getTitle() + ". Đánh giá lúc "
                + VietnamTime.format(record.getCreatedAt()) + ".");
        return "evaluationResult";
    }

    @Audited(AuditAction.DELETE_INTERVIEW)
    @PostMapping("/interviews/{id}/delete")
    public String deleteInterview(@PathVariable String id) {
        historyService.deleteInterview(id, userId());
        return "redirect:/profile/history";
    }

    @Audited(AuditAction.DELETE_EVALUATION)
    @PostMapping("/cv/{id}/delete")
    public String deleteEvaluation(@PathVariable String id) {
        historyService.deleteEvaluation(id, userId());
        return "redirect:/profile/history";
    }

    // Spring Security đã chặn khách ở /profile.
    private Long userId() {
        return AccountPrincipal.current().orElseThrow().getUserId();
    }
}
