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
import resumate.source.DTO.PracticeSettingsForm;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.AuditAction;
import resumate.source.Model.InterviewDifficulty;
import resumate.source.Model.InterviewLanguage;
import resumate.source.Model.InterviewLevel;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewPersona;
import resumate.source.Model.InterviewStyle;
import resumate.source.Model.InterviewType;
import resumate.source.Model.PracticePoint;
import resumate.source.Service.LiveInterviewSetupService;
import resumate.source.Service.PracticeService;
import resumate.source.Service.ProfileService;

import java.util.List;

/**
 * Mục Luyện tập trong trang tài khoản: điểm cần luyện, câu trả lời đã lưu và thiết lập mặc định.
 */
@Controller
@RequestMapping("/profile/practice")
public class PracticePageController {

    private final PracticeService practice;
    private final ProfileService profileService;
    private final LiveInterviewSetupService setupService;

    public PracticePageController(PracticeService practice, ProfileService profileService,
                                  LiveInterviewSetupService setupService) {
        this.practice = practice;
        this.profileService = profileService;
        this.setupService = setupService;
    }

    @GetMapping
    public String page(Model model) {
        List<PracticePoint> points = practice.points(userId());
        model.addAttribute("activePoints", points.stream().filter(point -> !point.isMastered()).toList());
        model.addAttribute("masteredPoints", points.stream().filter(PracticePoint::isMastered).toList());
        model.addAttribute("pointsPerSession", PracticeService.POINTS_PER_SESSION);
        model.addAttribute("answers", practice.answers(userId()));
        model.addAttribute("settings", practice.settings(userId()).orElseGet(PracticeSettingsForm::withDefaults));

        model.addAttribute("storageEnabled", profileService.isStorageEnabled());
        model.addAttribute("coachingAvailable", setupService.coachingAvailable());
        model.addAttribute("styles", InterviewStyle.values());
        model.addAttribute("modes", InterviewMode.values());
        model.addAttribute("levels", InterviewLevel.values());
        model.addAttribute("interviewTypes", InterviewType.values());
        model.addAttribute("difficulties", InterviewDifficulty.values());
        model.addAttribute("languages", InterviewLanguage.values());
        model.addAttribute("personas", InterviewPersona.values());
        model.addAttribute("voices", LiveInterviewPageController.VOICE_OPTIONS);
        return "practice";
    }

    @Audited(AuditAction.SAVE_PRACTICE_SETTINGS)
    @PostMapping("/settings")
    public String saveSettings(@ModelAttribute("settings") PracticeSettingsForm form, BindingResult bindingResult,
                               RedirectAttributes redirect) {
        return save(redirect, "Đã lưu thiết lập mặc định", () -> {
            String voice = form.getVoiceName();
            boolean voiceKnown = voice == null || voice.isEmpty()
                    || LiveInterviewPageController.VOICE_OPTIONS.contains(voice);

            if (bindingResult.hasErrors() || !voiceKnown) {
                throw new IllegalArgumentException("Một số lựa chọn không hợp lệ. Vui lòng chọn lại");
            }

            practice.saveSettings(userId(), form);
        });
    }

    @Audited(AuditAction.SAVE_PRACTICE_POINT)
    @PostMapping("/points")
    public String addPoint(@RequestParam String content, RedirectAttributes redirect) {
        return save(redirect, "Đã thêm điểm cần luyện", () -> practice.addPoint(userId(), content));
    }

    @Audited(AuditAction.SAVE_PRACTICE_POINT)
    @PostMapping("/points/{id}")
    public String editPoint(@PathVariable Long id, @RequestParam String content, RedirectAttributes redirect) {
        return save(redirect, "Đã sửa điểm cần luyện", () -> practice.editPoint(userId(), id, content));
    }

    @Audited(AuditAction.SAVE_PRACTICE_POINT)
    @PostMapping("/points/{id}/status")
    public String changeStatus(@PathVariable Long id, @RequestParam boolean mastered, RedirectAttributes redirect) {
        return save(redirect, mastered ? "Đã chuyển sang mục đã ổn" : "Đã chuyển về mục đang luyện",
                () -> practice.setMastered(userId(), id, mastered));
    }

    @Audited(AuditAction.DELETE_PRACTICE_POINT)
    @PostMapping("/points/{id}/delete")
    public String deletePoint(@PathVariable Long id, RedirectAttributes redirect) {
        return save(redirect, "Đã xóa điểm cần luyện", () -> practice.deletePoint(userId(), id));
    }

    @Audited(AuditAction.SAVE_ANSWER)
    @PostMapping("/answers/{id}")
    public String editAnswer(@PathVariable Long id, @RequestParam String answer, RedirectAttributes redirect) {
        return save(redirect, "Đã lưu câu trả lời", () -> practice.editAnswer(userId(), id, answer));
    }

    @Audited(AuditAction.DELETE_ANSWER)
    @PostMapping("/answers/{id}/delete")
    public String deleteAnswer(@PathVariable Long id, RedirectAttributes redirect) {
        return save(redirect, "Đã xóa câu trả lời", () -> practice.deleteAnswer(userId(), id));
    }

    private String save(RedirectAttributes redirect, String notice, Runnable action) {
        try {
            action.run();
            redirect.addFlashAttribute("notice", notice);
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }

        return "redirect:/profile/practice";
    }

    // Spring Security đã chặn khách ở /profile.
    private Long userId() {
        return AccountPrincipal.current().orElseThrow().getUserId();
    }
}
