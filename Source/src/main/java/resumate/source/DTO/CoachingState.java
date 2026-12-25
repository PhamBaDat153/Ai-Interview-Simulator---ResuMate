package resumate.source.DTO;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import resumate.source.Model.CoachingCard;

/**
 * Trạng thái luyện tập của câu hỏi hiện tại, hiển thị trên thẻ hướng dẫn.
 */
@NoArgsConstructor
@AllArgsConstructor
@Data
public class CoachingState {
    private CoachingCard card;

    // Lần trả lời sắp tới, bắt đầu từ 1.
    private int attempt;
    private int maxAttempts;
}
