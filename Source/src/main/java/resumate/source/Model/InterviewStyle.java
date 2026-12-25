package resumate.source.Model;

/**
 * Kiểu buổi tập: giả lập phỏng vấn thật (có chấm điểm) hoặc luyện tập có người hướng dẫn (không chấm điểm).
 */
public enum InterviewStyle {
    SIMULATION("Phỏng vấn thử"),
    COACHING("Luyện tập có hướng dẫn");

    // Nhãn tiếng Việt hiển thị trên giao diện.
    private final String label;

    InterviewStyle(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
