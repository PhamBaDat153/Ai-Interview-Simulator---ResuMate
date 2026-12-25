package resumate.source.Model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.util.List;

/**
 * Phần ghi lại cho một câu hỏi trong sổ tay luyện tập.
 */
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Data
public class CoachingNote {
    private String questionId;
    private String question;

    // Tóm tắt lần trả lời đầu tiên; rỗng nếu câu này chưa được luyện.
    @ToString.Exclude
    private String firstAnswer;

    // Câu trả lời ghép từ chính lời ứng viên, chỗ thiếu để trong ngoặc vuông.
    @ToString.Exclude
    private String improvedAnswer;

    private List<String> outline;
    private String takeaway;
}
