package resumate.source.Service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import resumate.source.DTO.JobIndexDocument;
import resumate.source.DTO.MatchView;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.JobSource;
import resumate.source.Service.ml.MlClient;

import java.time.Instant;
import java.util.List;

/**
 * Tìm yêu cầu trong mô tả công việc mà CV chưa có bằng chứng, để buổi phỏng vấn hỏi đúng chỗ còn thiếu.
 * Đây chỉ là gợi ý thêm cho AI: dịch vụ ML không chạy thì trả về danh sách rỗng và kế hoạch vẫn được tạo.
 */
@Service
public class RequirementGapFinder {

    private static final Logger log = LoggerFactory.getLogger(RequirementGapFinder.class);
    private static final int MAX_GAPS = 5;

    private final MlClient mlClient;

    public RequirementGapFinder(MlClient mlClient) {
        this.mlClient = mlClient;
    }

    public List<String> find(String cvText, String jdText) {
        JobIndexDocument job = new JobIndexDocument("jd", "", "", "", null,
                CandidateCvService.language(jdText).name().toLowerCase(), null, null, jdText, List.of(),
                JobSource.PLATFORM.name(), true, null, Instant.now().toString());

        try {
            return mlClient.match(job, cvText).candidates().stream()
                    .flatMap(item -> MatchView.of(item.explanation()).requirements().stream())
                    .filter(item -> item.must() && !item.covered())
                    .map(MatchView.Requirement::text)
                    .limit(MAX_GAPS)
                    .toList();
        } catch (AiServiceException | IllegalArgumentException exception) {
            log.info("Tạo kế hoạch phỏng vấn không có gợi ý khoảng trống: {}", exception.getMessage());
            return List.of();
        }
    }
}
