package resumate.source.Controller;

import resumate.source.Configuration.Audited;
import resumate.source.Configuration.ContentPolicy;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.AuditAction;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import resumate.source.DTO.CoachingNotebookView;
import resumate.source.DTO.CreateInterviewSessionRequest;
import resumate.source.DTO.LiveReportView;
import resumate.source.Model.FeedbackTiming;
import resumate.source.Model.InterviewDifficulty;
import resumate.source.Model.InterviewLanguage;
import resumate.source.Model.InterviewLevel;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewNotFoundException;
import resumate.source.Model.InterviewPersona;
import resumate.source.Model.InterviewOwner;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewStyle;
import resumate.source.Model.InterviewType;
import resumate.source.Model.PlannedQuestion;
import resumate.source.Service.CoachingNotebookService;
import resumate.source.Service.InterviewConfigMapper;
import resumate.source.Service.InterviewPromptBuilder;
import resumate.source.Service.InterviewMetricsCalculator;
import resumate.source.Service.InterviewReportService;
import resumate.source.Service.LiveInterviewRules;
import resumate.source.Service.LiveInterviewSessionService;
import resumate.source.Service.LiveInterviewSetupService;
import resumate.source.Service.AuditTrail;
import resumate.source.Service.PracticeService;
import resumate.source.Service.ProfileService;
import resumate.source.Service.UsageLimits;
import resumate.source.Ultilities.VietnamTime;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Các trang của tính năng phỏng vấn trực tiếp: thiết lập, phòng chờ, phòng phỏng vấn, kết quả.
 */
@Controller
@RequestMapping("/interview/live")
public class LiveInterviewPageController {

    // Các giọng đọc dựng sẵn của Gemini Live API (để trống = giọng mặc định).
    static final List<String> VOICE_OPTIONS = List.of(
            "Kore", "Puck", "Charon", "Fenrir", "Aoede", "Leda", "Orus", "Zephyr");

    private final LiveInterviewSetupService setupService;
    private final LiveInterviewSessionService sessionService;
    private final InterviewReportService reportService;
    private final CoachingNotebookService notebookService;
    private final InterviewMetricsCalculator metricsCalculator;
    private final InterviewPromptBuilder promptBuilder;
    private final ProfileService profileService;
    private final PracticeService practice;
    private final UsageLimits limits;

    public LiveInterviewPageController(
            LiveInterviewSetupService setupService,
            LiveInterviewSessionService sessionService,
            InterviewReportService reportService,
            CoachingNotebookService notebookService,
            InterviewMetricsCalculator metricsCalculator,
            InterviewPromptBuilder promptBuilder,
            ProfileService profileService,
            PracticeService practice,
            UsageLimits limits) {
        this.setupService = setupService;
        this.sessionService = sessionService;
        this.reportService = reportService;
        this.notebookService = notebookService;
        this.metricsCalculator = metricsCalculator;
        this.promptBuilder = promptBuilder;
        this.profileService = profileService;
        this.practice = practice;
        this.limits = limits;
    }

    @GetMapping("/setup")
    public String setupPage(
            @RequestParam(value = "uploadError", required = false) String uploadError,
            @RequestParam(value = "from", required = false) String fromInterviewId,
            @RequestParam(value = "style", required = false) InterviewStyle style,
            HttpSession httpSession,
            Model model) {

        CreateInterviewSessionRequest form = initialForm(fromInterviewId, httpSession);

        // Từ sổ tay luyện tập sang phỏng vấn thử với cùng CV và mô tả công việc, hoặc ngược lại.
        if (style != null) {
            form.setStyle(style);
        }

        if (!setupService.voiceAvailable()) {
            form.setMode(InterviewMode.TEXT);
        }

        model.addAttribute("form", form);

        if (uploadError != null) {
            model.addAttribute("error",
                    "File tải lên vượt quá dung lượng cho phép (tối đa 5MB mỗi file)");
        }

        addOptions(model);
        return "liveSetup";
    }

    @Audited(AuditAction.CREATE_INTERVIEW)
    @PostMapping("/setup")
    public String createSession(
            @ModelAttribute("form") CreateInterviewSessionRequest form,
            BindingResult bindingResult,
            HttpServletRequest request,
            HttpSession httpSession,
            Model model) {

        // Giá trị không chuyển được sang enum/số (ví dụ form bị chỉnh sửa) → báo lỗi chung.
        if (bindingResult.hasErrors()) {
            model.addAttribute("error",
                    "Một số giá trị cấu hình không hợp lệ. Vui lòng kiểm tra lại.");
            addOptions(model);
            return "liveSetup";
        }

        try {
            limits.useAi(request.getRemoteAddr());

            if (form.isUseSavedCv()) {
                form.setCvText(null);
                form.setCvFile(profileService.loadCurrentUserCv());
            }

            InterviewSession session = setupService.create(form, InterviewOwner.current(httpSession));
            AuditTrail.detail(session.getId());
            return "redirect:/interview/live/" + session.getId();
        } catch (IllegalArgumentException | IllegalStateException exception) {
            // Hiển thị lại form với dữ liệu người dùng đã nhập.
            model.addAttribute("error", exception.getMessage());
            addOptions(model);
            return "liveSetup";
        }
    }

    @GetMapping("/{id}")
    public String lobby(@PathVariable String id, HttpSession httpSession, Model model) {

        InterviewSession session = sessionService.getOwned(id, InterviewOwner.current(httpSession));

        model.addAttribute("interview", session);
        return "liveLobby";
    }

    @GetMapping("/{id}/room")
    public String room(@PathVariable String id, HttpSession httpSession, HttpServletResponse response, Model model) {

        InterviewSession session = sessionService.getOwned(id, InterviewOwner.current(httpSession));

        sessionService.completeIfTimeUp(session);

        // Buổi phỏng vấn đã kết thúc thì chuyển thẳng tới trang kết quả.
        if (LiveInterviewRules.isEnded(session)) {
            return "redirect:/interview/live/" + id + "/report";
        }

        model.addAttribute("interview", session);

        // Dữ liệu cho trình duyệt: chỉ ID câu hỏi (không có nội dung) và các thông báo hệ thống.
        model.addAttribute("questionIds", String.join(",", session.getPlan().getQuestions().stream()
                .map(PlannedQuestion::getId)
                .toList()));
        model.addAttribute("kickoffText", promptBuilder.kickoffNote(session.getConfig().getLanguage()));
        model.addAttribute("oneMinuteText", promptBuilder.oneMinuteNote(session.getConfig().getLanguage()));
        model.addAttribute("resumeText", promptBuilder.resumeNote(session.getConfig().getLanguage()));

        if (session.getConfig().isCoaching()) {
            model.addAttribute("hintText", promptBuilder.hintNote(session.getConfig().getLanguage()));
            model.addAttribute("nextText", promptBuilder.nextQuestionNote(session.getConfig().getLanguage()));
        }

        if (session.getConfig().getMode() == InterviewMode.VOICE) {
            response.setHeader(ContentPolicy.HEADER, ContentPolicy.VOICE_ROOM);
        }

        return "liveRoom";
    }

    /**
     * Không dùng được micro: tiếp tục cùng bộ câu hỏi bằng tin nhắn.
     */
    @PostMapping("/{id}/use-text")
    public String useText(@PathVariable String id, HttpSession httpSession) {
        InterviewSession session = sessionService.getOwned(id, InterviewOwner.current(httpSession));

        if (!LiveInterviewRules.isEnded(session)) {
            sessionService.switchToText(session);
        }

        return "redirect:/interview/live/" + id + "/room";
    }

    /**
     * Trang báo cáo: tạo báo cáo bằng AI ở lần xem đầu tiên, các lần sau dùng bản đã lưu.
     */
    @Audited(AuditAction.VIEW_REPORT)
    @GetMapping("/{id}/report")
    public String report(@PathVariable String id, HttpSession httpSession, Model model) {

        InterviewSession session = sessionService.getOwned(id, InterviewOwner.current(httpSession));

        sessionService.completeIfTimeUp(session);

        // Chưa kết thúc thì quay lại phòng phỏng vấn.
        if (!LiveInterviewRules.isEnded(session)) {
            return "redirect:/interview/live/" + id + "/room";
        }

        if (session.getConfig().isCoaching()) {
            return notebook(session, model);
        }

        LiveReportView view;

        try {
            view = reportService.getOrCreateReport(session);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            // Tạo báo cáo lỗi: vẫn hiển thị chỉ số và transcript, kèm nút thử lại.
            model.addAttribute("error", exception.getMessage());
            view = LiveReportView.builder()
                    .metrics(metricsCalculator.calculate(session))
                    .build();
        }

        model.addAttribute("view", view);
        addSessionDetails(session, model);
        return "liveReport";
    }

    private String notebook(InterviewSession session, Model model) {
        CoachingNotebookView view;

        try {
            view = notebookService.getOrCreate(session);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            // Soạn sổ tay lỗi: vẫn hiển thị hội thoại, kèm nút thử lại.
            model.addAttribute("error", exception.getMessage());
            view = new CoachingNotebookView(null, false);
        }

        model.addAttribute("view", view);
        addSessionDetails(session, model);
        return "coachingNotebook";
    }

    // ===================== Lưu vào hồ sơ luyện tập =====================

    /**
     * Lưu một gợi ý của sổ tay hoặc báo cáo thành điểm cần luyện. Trình duyệt chỉ gửi số thứ tự.
     */
    @Audited(AuditAction.SAVE_PRACTICE_POINT)
    @PostMapping("/{id}/practice-points")
    public String savePoint(@PathVariable String id, @RequestParam int index,
                            HttpSession httpSession, RedirectAttributes redirect) {
        List<String> suggestions = suggestions(sessionService.getOwned(id, InterviewOwner.current(httpSession)));

        return saveToPractice(id, "luyen-tiep", redirect, userId -> {
            if (index < 0 || index >= suggestions.size()) {
                throw new IllegalArgumentException("Không tìm thấy gợi ý này");
            }

            practice.addPoint(userId, suggestions.get(index));
        });
    }

    @Audited(AuditAction.SAVE_ANSWER)
    @PostMapping("/{id}/saved-answers")
    public String saveAnswer(@PathVariable String id, @RequestParam String questionId,
                             HttpSession httpSession, RedirectAttributes redirect) {
        InterviewSession session = sessionService.getOwned(id, InterviewOwner.current(httpSession));
        boolean known = session.getPlan().getQuestions().stream()
                .anyMatch(question -> question.getId().equals(questionId));

        return saveToPractice(id, known ? questionId : "", redirect,
                userId -> practice.saveAnswer(userId, session, questionId));
    }

    private String saveToPractice(String id, String anchor, RedirectAttributes redirect, Consumer<Long> action) {
        Long userId = userId();

        if (userId == null) {
            return "redirect:/login";
        }

        try {
            action.accept(userId);
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("practiceError", exception.getMessage());
            return "redirect:/interview/live/" + id + "/report";
        }

        return "redirect:/interview/live/" + id + "/report" + (anchor.isEmpty() ? "" : "#" + anchor);
    }

    /**
     * Những việc AI khuyên luyện tiếp sau buổi này.
     */
    private static List<String> suggestions(InterviewSession session) {
        List<String> items = session.getConfig().isCoaching()
                ? (session.getCoachingNotebook() == null ? null : session.getCoachingNotebook().getNextSteps())
                : (session.getReport() == null ? null : session.getReport().getImprovements());
        return items == null ? List.of() : items;
    }

    private void addSessionDetails(InterviewSession session, Model model) {
        List<String> suggestions = suggestions(session);
        Long userId = userId();
        Set<String> saved = userId == null ? Set.of() : practice.activePointTexts(userId);
        model.addAttribute("suggestionSaved", suggestions.stream()
                .map(text -> saved.contains(PracticeService.key(text)))
                .toList());
        model.addAttribute("savedQuestionIds",
                userId == null ? Set.of() : practice.savedQuestionIds(userId, session.getId()));
        model.addAttribute("interview", session);
        model.addAttribute("state", sessionService.state(session));
        Instant interviewTime = session.getStartedAt() != null
                ? session.getStartedAt()
                : (session.getCreatedAt() != null ? session.getCreatedAt() : Instant.now());
        model.addAttribute("interviewDate", VietnamTime.format(interviewTime));
    }

    /**
     * Form mặc định, hoặc form điền sẵn từ buổi phỏng vấn trước của chính người dùng.
     */
    private CreateInterviewSessionRequest initialForm(String fromInterviewId, HttpSession httpSession) {
        if (fromInterviewId == null || fromInterviewId.isBlank()) {
            return newForm();
        }

        try {
            InterviewSession previous = sessionService.getOwned(fromInterviewId, InterviewOwner.current(httpSession));
            return CreateInterviewSessionRequest.fromSession(previous);
        } catch (InterviewNotFoundException exception) {
            // Buổi cũ không tồn tại hoặc đã hết hạn: dùng form mặc định.
            return newForm();
        }
    }

    private CreateInterviewSessionRequest newForm() {
        CreateInterviewSessionRequest form = practice.newInterviewForm(userId(), setupService.coachingAvailable());

        if (form.getStyle() == InterviewStyle.COACHING) {
            form.setQuestionCount(InterviewConfigMapper.COACHING_DEFAULT_QUESTIONS);
        }

        return form;
    }

    // null khi là khách.
    private static Long userId() {
        return AccountPrincipal.current().map(AccountPrincipal::getUserId).orElse(null);
    }

    @ExceptionHandler(InterviewNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public String interviewNotFound() {
        return "liveNotFound";
    }

    private void addOptions(Model model) {
        model.addAttribute("modes", InterviewMode.values());
        model.addAttribute("styles", InterviewStyle.values());
        model.addAttribute("coachingAvailable", setupService.coachingAvailable());
        model.addAttribute("voiceAvailable", setupService.voiceAvailable());
        model.addAttribute("coachingMinutesPerQuestion", InterviewConfigMapper.COACHING_MINUTES_PER_QUESTION);
        model.addAttribute("coachingMaxQuestions", InterviewConfigMapper.COACHING_MAX_QUESTIONS);
        model.addAttribute("levels", InterviewLevel.values());
        model.addAttribute("interviewTypes", InterviewType.values());
        model.addAttribute("difficulties", InterviewDifficulty.values());
        model.addAttribute("languages", InterviewLanguage.values());
        model.addAttribute("personas", InterviewPersona.values());
        model.addAttribute("feedbackTimings", FeedbackTiming.values());
        model.addAttribute("minutesPerQuestion", InterviewConfigMapper.MINUTES_PER_QUESTION);
        model.addAttribute("minQuestions", InterviewConfigMapper.MIN_QUESTIONS);
        model.addAttribute("maxQuestions", InterviewConfigMapper.MAX_QUESTIONS);
        model.addAttribute("maxFollowUps", InterviewConfigMapper.MAX_FOLLOW_UPS);
        model.addAttribute("voices", VOICE_OPTIONS);
        model.addAttribute("practicePoints", practice.pointsForSession(userId()));
    }
}
