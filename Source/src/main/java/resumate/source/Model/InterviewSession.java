package resumate.source.Model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Một buổi phỏng vấn trực tiếp, được lưu trong bộ nhớ.
 */
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Data
public class InterviewSession {
    private String id;

    // ID của HttpSession đã tạo buổi phỏng vấn; chỉ session này được truy cập.
    @ToString.Exclude
    @JsonIgnore
    private String ownerSessionId;
    // Tài khoản sở hữu; null nếu là khách. Đã có tài khoản thì chỉ tài khoản đó được truy cập.
    private Long ownerUserId;

    // Không đưa CV/JD/transcript vào toString để tránh ghi dữ liệu cá nhân ra log.
    @ToString.Exclude
    private String cvText;

    @ToString.Exclude
    private String jdText;

    private InterviewConfig config;

    @ToString.Exclude
    private InterviewPlan plan;

    private InterviewStatus status;

    @ToString.Exclude
    @Builder.Default
    private List<TranscriptTurn> transcript = new ArrayList<>();

    // ID câu hỏi chính đang được hỏi (q1, q2...), dùng để hiển thị tiến độ.
    private String currentQuestionId;

    // Báo cáo đánh giá, chỉ được tạo một lần rồi lưu lại.
    @ToString.Exclude
    private InterviewReport report;

    // Chế độ luyện tập: thẻ hướng dẫn và số lần đã trả lời câu hiện tại, sổ tay cuối buổi.
    @ToString.Exclude
    private CoachingCard coachingCard;
    // Kiểu Integer để vẫn đọc được các buổi lưu trong lịch sử trước khi có trường này.
    private Integer coachingAttempts;

    @ToString.Exclude
    private CoachingNotebook coachingNotebook;

    // Số lần đã cấp ephemeral token cho buổi phỏng vấn (giới hạn khi kết nối lại).
    private int tokenMints;

    // Dòng số liệu ẩn danh của buổi này; chỉ giữ trong bộ nhớ, xem InterviewStatService.
    @ToString.Exclude
    @JsonIgnore
    private Long statId;

    private Instant createdAt;
    private Instant startedAt;
    private Instant endedAt;

    public int getCoachingAttempts() {
        return coachingAttempts == null ? 0 : coachingAttempts;
    }
}
