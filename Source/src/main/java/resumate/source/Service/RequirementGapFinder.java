package resumate.source.Service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import resumate.source.DTO.CvMatchResponse;
import resumate.source.Model.AiServiceException;
import resumate.source.Service.ml.MlClient;

import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Tìm yêu cầu trong mô tả công việc mà CV chưa có bằng chứng, để buổi phỏng vấn hỏi đúng chỗ còn thiếu.
 * Đây chỉ là gợi ý thêm cho AI: dịch vụ ML không chạy thì trả về danh sách rỗng và kế hoạch vẫn được tạo.
 */
@Service
public class RequirementGapFinder {

    private static final Logger log = LoggerFactory.getLogger(RequirementGapFinder.class);
    private static final int MAX_GAPS = 5;
    private static final Pattern VIETNAMESE = Pattern.compile("[ăâđêôơưàảãáạằẳẵắặầẩẫấậèẻẽéẹềểễếệìỉĩíịòỏõóọồổỗốộờởỡớợùủũúụừửữứựỳỷỹýỵ]",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private final MlClient mlClient;

    public RequirementGapFinder(MlClient mlClient) {
        this.mlClient = mlClient;
    }

    public List<String> find(String cvText, String jdText) {
        try {
            return mlClient.match(cvText, jdText, language(jdText)).candidates().stream()
                    .filter(candidate -> candidate.explanation() != null && candidate.explanation().coverage() != null)
                    .flatMap(candidate -> candidate.explanation().coverage().stream())
                    .filter(item -> item.requirement() != null && item.requirement().text() != null)
                    .filter(item -> item.must() && !item.covered())
                    // Phần thiếu nhiều nhất lên trước.
                    .sorted(Comparator.comparingDouble(CvMatchResponse.Requirement::score))
                    .map(item -> item.requirement().text())
                    .limit(MAX_GAPS)
                    .toList();
        } catch (AiServiceException | IllegalArgumentException exception) {
            log.info("Tạo kế hoạch phỏng vấn không có gợi ý khoảng trống: {}", exception.getMessage());
            return List.of();
        }
    }

    /**
     * Văn bản tiếng Anh vẫn có thể có tên riêng tiếng Việt nên xét tỉ lệ chữ có dấu (tiếng Việt thường trên 10%).
     */
    static String language(String text) {
        long letters = text.codePoints().filter(Character::isLetter).count();
        long marked = VIETNAMESE.matcher(text).results().count();
        return letters > 0 && marked * 25 >= letters ? "vi" : "en";
    }
}
