package resumate.source.DTO;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import resumate.source.Model.CoachingCard;

/**
 * Kết quả JSON AI trả về cho mỗi lượt nhắn tin ở chế độ luyện tập.
 */
@NoArgsConstructor
@Data
@EqualsAndHashCode(callSuper = true)
public class CoachTurnResult extends TextTurnResult {

    // true khi tin nhắn cuối của ứng viên là một lần trả lời câu hỏi (không phải hỏi lại hay xin giải thích).
    private Boolean answered;

    private CoachingCard card;
}
