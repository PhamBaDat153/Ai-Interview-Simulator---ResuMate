package resumate.source.Model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Thẻ hướng dẫn cho câu hỏi hiện tại ở chế độ luyện tập. Trường nào chưa có thì để null.
 */
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Data
public class CoachingCard {

    static final int MAX_STEPS = 5;
    static final int MAX_CHARS = 400;

    // Nhà tuyển dụng muốn biết điều gì qua câu hỏi này.
    private String goal;

    // Dàn ý câu trả lời.
    private List<String> outline;

    // Một việc cần làm ở lần trả lời tới.
    private String focus;

    // Câu mở đầu có chỗ trống để ứng viên tự điền.
    private String starter;

    /**
     * Cập nhật thẻ của cùng một câu hỏi: AI bỏ trống trường nào thì giữ nội dung cũ của trường đó.
     */
    public static CoachingCard merge(CoachingCard previous, CoachingCard update) {
        CoachingCard old = previous == null ? new CoachingCard() : previous;
        CoachingCard fresh = update == null ? new CoachingCard() : update;
        List<String> steps = fresh.outline == null ? List.of() : fresh.outline.stream()
                .map(CoachingCard::clean)
                .filter(step -> step != null)
                .limit(MAX_STEPS)
                .toList();

        return new CoachingCard(
                clean(fresh.goal) == null ? old.goal : clean(fresh.goal),
                steps.isEmpty() ? old.outline : steps,
                clean(fresh.focus) == null ? old.focus : clean(fresh.focus),
                clean(fresh.starter) == null ? old.starter : clean(fresh.starter));
    }

    private static String clean(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }

        String value = text.trim();
        return value.length() <= MAX_CHARS ? value : value.substring(0, MAX_CHARS) + "...";
    }
}
