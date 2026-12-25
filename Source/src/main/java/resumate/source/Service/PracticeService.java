package resumate.source.Service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.DTO.CreateInterviewSessionRequest;
import resumate.source.DTO.PracticeSettingsForm;
import resumate.source.Model.CoachingNote;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewStyle;
import resumate.source.Model.PracticePoint;
import resumate.source.Model.PracticeSettings;
import resumate.source.Model.SavedAnswer;
import resumate.source.Model.UserAccount;
import resumate.source.Repository.PracticePointRepository;
import resumate.source.Repository.PracticeSettingsRepository;
import resumate.source.Repository.SavedAnswerRepository;
import resumate.source.Repository.UserAccountRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static resumate.source.Service.AccountService.require;

/**
 * Hồ sơ luyện tập của người dùng: thiết lập mặc định, điểm cần luyện và câu trả lời đã lưu.
 * Mọi mục đều do người dùng tự lưu; AI không tự ghi vào đây.
 */
@Service
public class PracticeService {

    public static final int MAX_POINTS = 50;
    public static final int MAX_ANSWERS = 100;
    // Số điểm đưa vào mỗi buổi tập: nhiều hơn thì buổi tập bị loãng.
    public static final int POINTS_PER_SESSION = 5;

    private final PracticeSettingsRepository settings;
    private final PracticePointRepository points;
    private final SavedAnswerRepository answers;
    private final UserAccountRepository users;

    public PracticeService(PracticeSettingsRepository settings,
                           PracticePointRepository points,
                           SavedAnswerRepository answers,
                           UserAccountRepository users) {
        this.settings = settings;
        this.points = points;
        this.answers = answers;
        this.users = users;
    }

    // ===================== Thiết lập mặc định =====================

    public Optional<PracticeSettingsForm> settings(Long userId) {
        return settings.findById(userId).map(PracticeSettingsForm::from);
    }

    @Transactional
    public void saveSettings(Long userId, PracticeSettingsForm form) {
        require(form.getLevel() != null && form.getInterviewType() != null && form.getDifficulty() != null
                && form.getLanguage() != null && form.getPersona() != null && form.getMode() != null,
                "Vui lòng chọn đủ các mục");

        PracticeSettings row = settings.findById(userId).orElseGet(() -> {
            PracticeSettings created = new PracticeSettings();
            created.setUser(users.getReferenceById(userId));
            return created;
        });
        // Lựa chọn này bị ẩn khi mô hình AI đang dùng không hỗ trợ luyện tập.
        if (form.getStyle() != null) {
            row.setStyle(form.getStyle());
        } else if (row.getStyle() == null) {
            row.setStyle(InterviewStyle.SIMULATION);
        }
        row.setMode(form.getMode());
        row.setLevel(form.getLevel());
        row.setInterviewType(form.getInterviewType());
        row.setDifficulty(form.getDifficulty());
        row.setLanguage(form.getLanguage());
        row.setPersona(form.getPersona());
        row.setVoiceName(form.getVoiceName() == null || form.getVoiceName().isBlank() ? null : form.getVoiceName());
        settings.save(row);
    }

    /**
     * Form tạo buổi phỏng vấn, điền sẵn theo hồ sơ của người dùng.
     */
    public CreateInterviewSessionRequest newInterviewForm(Long userId, boolean coachingAvailable) {
        CreateInterviewSessionRequest form = CreateInterviewSessionRequest.withDefaults();

        if (userId == null) {
            return form;
        }

        form.setTargetPosition(users.findById(userId).map(UserAccount::getDesiredPosition).orElse(null));
        settings(userId).ifPresent(saved -> {
            form.setStyle(coachingAvailable ? saved.getStyle() : InterviewStyle.SIMULATION);
            form.setMode(saved.getMode());
            form.setLevel(saved.getLevel());
            form.setInterviewType(saved.getInterviewType());
            form.setDifficulty(saved.getDifficulty());
            form.setLanguage(saved.getLanguage());
            form.setPersona(saved.getPersona());
            form.setVoiceName(saved.getVoiceName());
        });
        return form;
    }

    // ===================== Điểm cần luyện =====================

    public List<PracticePoint> points(Long userId) {
        return points.findByUserIdOrderByCreatedAtDescIdDesc(userId);
    }

    /**
     * Các điểm đưa vào buổi tập mới: những điểm đang luyện được thêm gần đây nhất.
     */
    public List<String> pointsForSession(Long userId) {
        return userId == null ? List.of() : points(userId).stream()
                .filter(point -> !point.isMastered())
                .limit(POINTS_PER_SESSION)
                .map(PracticePoint::getContent)
                .toList();
    }

    @Transactional
    public void addPoint(Long userId, String text) {
        String content = pointText(text);
        List<PracticePoint> current = points(userId);
        Optional<PracticePoint> same = current.stream()
                .filter(point -> point.getContent().equalsIgnoreCase(content))
                .findFirst();

        // Thêm lại một điểm đã ổn nghĩa là muốn luyện tiếp.
        if (same.isPresent()) {
            same.get().setMastered(false);
            return;
        }

        require(current.size() < MAX_POINTS,
                "Đã đủ " + MAX_POINTS + " điểm cần luyện. Hãy xóa bớt điểm không cần nữa");

        PracticePoint point = new PracticePoint();
        point.setUser(users.getReferenceById(userId));
        point.setContent(content);
        point.setCreatedAt(Instant.now());
        points.save(point);
    }

    @Transactional
    public void editPoint(Long userId, Long id, String text) {
        point(userId, id).setContent(pointText(text));
    }

    @Transactional
    public void setMastered(Long userId, Long id, boolean mastered) {
        point(userId, id).setMastered(mastered);
    }

    public void deletePoint(Long userId, Long id) {
        points.deleteByIdAndUserId(id, userId);
    }

    /**
     * Những gợi ý của AI đã có trong danh sách, để không hiện lại nút lưu.
     */
    public Set<String> activePointTexts(Long userId) {
        return points(userId).stream()
                .filter(point -> !point.isMastered())
                .map(point -> key(point.getContent()))
                .collect(Collectors.toSet());
    }

    /**
     * Dạng dùng để so sánh hai điểm với nhau.
     */
    public static String key(String text) {
        return shorten(oneLine(text)).toLowerCase();
    }

    private PracticePoint point(Long userId, Long id) {
        return points.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy điểm cần luyện này"));
    }

    private static String pointText(String text) {
        String content = oneLine(text);
        require(!content.isEmpty(), "Hãy nhập điểm bạn muốn luyện");
        return shorten(content);
    }

    // Một dòng duy nhất: nội dung này được đưa vào danh sách gửi cho AI.
    private static String oneLine(String text) {
        return text == null ? "" : text.strip().replaceAll("\\s+", " ");
    }

    private static String shorten(String text) {
        return text.length() <= PracticePoint.MAX_LENGTH
                ? text
                : text.substring(0, PracticePoint.MAX_LENGTH - 3) + "...";
    }

    // ===================== Câu trả lời đã lưu =====================

    public List<SavedAnswer> answers(Long userId) {
        return answers.findByUserIdOrderByCreatedAtDescIdDesc(userId);
    }

    /**
     * ID các câu của một buổi tập đã được lưu.
     */
    public Set<String> savedQuestionIds(Long userId, String interviewId) {
        return answers.findByUserIdAndInterviewId(userId, interviewId).stream()
                .map(SavedAnswer::getQuestionId)
                .collect(Collectors.toSet());
    }

    /**
     * Lưu câu trả lời hoàn chỉnh trong sổ tay. Nội dung lấy từ buổi tập, không lấy từ trình duyệt.
     */
    @Transactional
    public void saveAnswer(Long userId, InterviewSession session, String questionId) {
        CoachingNote note = session.getCoachingNotebook() == null ? null
                : session.getCoachingNotebook().getNotes().stream()
                        .filter(item -> item.getQuestionId().equals(questionId))
                        .findFirst().orElse(null);

        require(note != null && note.getImprovedAnswer() != null && !note.getImprovedAnswer().isBlank(),
                "Câu này chưa có câu trả lời để lưu");

        if (savedQuestionIds(userId, session.getId()).contains(questionId)) {
            return;
        }

        require(answers.countByUserId(userId) < MAX_ANSWERS,
                "Đã đủ " + MAX_ANSWERS + " câu trả lời. Hãy xóa bớt câu không cần nữa");

        SavedAnswer answer = new SavedAnswer();
        answer.setUser(users.getReferenceById(userId));
        answer.setInterviewId(session.getId());
        answer.setQuestionId(questionId);
        String position = session.getPlan().getPosition();
        answer.setPosition(position.length() <= 255 ? position : position.substring(0, 255));
        answer.setQuestion(note.getQuestion());
        answer.setAnswer(note.getImprovedAnswer());
        answer.setOutline(note.getOutline() == null || note.getOutline().isEmpty()
                ? null
                : note.getOutline().stream().map(PracticeService::oneLine).collect(Collectors.joining("\n")));
        answer.setTakeaway(note.getTakeaway());
        answer.setCreatedAt(Instant.now());
        answers.save(answer);
    }

    @Transactional
    public void editAnswer(Long userId, Long id, String text) {
        String content = text == null ? "" : text.replace("\r\n", "\n").strip();
        require(!content.isEmpty(), "Câu trả lời không được để trống");
        require(content.length() <= SavedAnswer.MAX_ANSWER_LENGTH,
                "Câu trả lời tối đa " + SavedAnswer.MAX_ANSWER_LENGTH + " ký tự");

        answers.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy câu trả lời này"))
                .setAnswer(content);
    }

    public void deleteAnswer(Long userId, Long id) {
        answers.deleteByIdAndUserId(id, userId);
    }

    // ===================== Xóa =====================

    @Transactional
    public void deleteAllOf(Long userId) {
        settings.removeAllOf(userId);
        points.removeAllOf(userId);
        answers.removeAllOf(userId);
    }
}
