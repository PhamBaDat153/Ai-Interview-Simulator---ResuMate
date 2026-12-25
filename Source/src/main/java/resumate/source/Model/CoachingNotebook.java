package resumate.source.Model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Sổ tay sau buổi luyện tập. Không có điểm hay kết luận tuyển dụng.
 */
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Data
public class CoachingNotebook {
    private List<CoachingNote> notes;

    // Những việc nên luyện tiếp.
    private List<String> nextSteps;
}
