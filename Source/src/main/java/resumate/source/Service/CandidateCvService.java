package resumate.source.Service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import resumate.source.DTO.CandidateCvView;
import resumate.source.DTO.SecurityScanResult;
import resumate.source.Model.CandidateCv;
import resumate.source.Model.InterviewLanguage;
import resumate.source.Repository.CandidateCvRepository;
import resumate.source.Repository.UserAccountRepository;
import resumate.source.Service.ml.MlClient;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static resumate.source.Service.AccountService.require;

/**
 * CV tìm việc của ứng viên. Bản gốc chỉ nằm trong bộ nhớ lúc xử lý; chỉ bản đã ẩn thông tin cá nhân được lưu.
 */
@Service
public class CandidateCvService {

    static final int MAX_CHARS = LiveInterviewSetupService.MAX_DOCUMENT_CHARS;

    private static final Pattern VIETNAMESE = Pattern.compile("[ăâđêôơưàảãáạằẳẵắặầẩẫấậèẻẽéẹềểễếệìỉĩíịòỏõóọồổỗốộờởỡớợùủũúụừửữứựỳỷỹýỵ]",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Tên loại thông tin mà ml/security/pii_scrub.py trả về.
    private static final Map<String, String> LABELS = Map.of(
            "EMAIL", "email",
            "PHONE", "số điện thoại",
            "ID_NUMBER", "số giấy tờ",
            "URL", "liên kết cá nhân",
            "ADDRESS", "địa chỉ",
            "DATE_OF_BIRTH", "ngày sinh",
            "PRIVATE", "thông tin riêng (giới tính, hôn nhân…)",
            "NAME", "họ tên");

    private final CandidateCvRepository cvs;
    private final UserAccountRepository users;
    private final DocumentInputService documents;
    private final MlClient mlClient;

    public CandidateCvService(CandidateCvRepository cvs, UserAccountRepository users,
                              DocumentInputService documents, MlClient mlClient) {
        this.cvs = cvs;
        this.users = users;
        this.documents = documents;
        this.mlClient = mlClient;
    }

    public Optional<CandidateCvView> find(Long userId) {
        return cvs.findByUserId(userId).map(CandidateCvView::of);
    }

    public Optional<String> text(Long userId) {
        return cvs.findByUserId(userId).map(CandidateCv::getScrubbedText);
    }

    public void save(Long userId, String text, MultipartFile file, boolean consent, boolean researchConsent) {
        require(consent, "Cần đồng ý lưu CV đã ẩn thông tin cá nhân thì mới dùng được tính năng này");

        String content = documents.resolve(text, file, "CV").replace("\r\n", "\n").trim();
        require(content.length() <= MAX_CHARS, "CV quá dài. Vui lòng rút gọn còn tối đa 20.000 ký tự.");

        SecurityScanResult scan = mlClient.scan(content, "CV");
        Instant now = Instant.now();

        CandidateCv cv = cvs.findByUserId(userId).orElseGet(() -> {
            CandidateCv created = new CandidateCv();
            created.setUser(users.getReferenceById(userId));
            return created;
        });
        cv.setScrubbedText(scan.scrubbedText());
        cv.setLanguage(language(content));
        cv.setHiddenSummary(summary(scan.counts()));
        cv.setInjectionFlagged(scan.injectionFlagged());
        cv.setConsentAt(now);
        cv.setResearchConsentAt(researchConsent ? now : null);
        cv.setUpdatedAt(now);
        cvs.save(cv);
    }

    @Transactional
    public void setResearchConsent(Long userId, boolean consent) {
        CandidateCv cv = cvs.findByUserId(userId)
                .orElseThrow(() -> new IllegalArgumentException("Bạn chưa lưu CV tìm việc"));
        cv.setResearchConsentAt(consent ? Instant.now() : null);
    }

    public void delete(Long userId) {
        cvs.removeAllOf(userId);
    }

    /**
     * CV tiếng Anh vẫn có thể có tên riêng tiếng Việt nên xét tỉ lệ chữ có dấu (tiếng Việt thường trên 10%).
     */
    static InterviewLanguage language(String text) {
        long letters = text.codePoints().filter(Character::isLetter).count();
        long marked = VIETNAMESE.matcher(text).results().count();
        return letters > 0 && marked * 25 >= letters ? InterviewLanguage.VI : InterviewLanguage.EN;
    }

    private static String summary(Map<String, Integer> counts) {
        if (counts == null) {
            return null;
        }

        List<String> parts = counts.entrySet().stream()
                .filter(entry -> entry.getValue() != null && entry.getValue() > 0)
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> entry.getValue() + " " + LABELS.getOrDefault(entry.getKey(), "thông tin khác"))
                .toList();
        return parts.isEmpty() ? null : parts.stream().collect(Collectors.joining(", "));
    }
}
