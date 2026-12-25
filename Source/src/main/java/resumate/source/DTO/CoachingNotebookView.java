package resumate.source.DTO;

import resumate.source.Model.CoachingNotebook;

/**
 * Dữ liệu trang sổ tay. notebook là null khi ứng viên chưa trả lời câu nào hoặc tạo sổ tay bị lỗi.
 */
public record CoachingNotebookView(CoachingNotebook notebook, boolean insufficientData) {
}
