package resumate.source.Service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import resumate.source.DTO.FeedbackItem;
import resumate.source.Model.Feedback;
import resumate.source.Model.FeedbackFeature;
import resumate.source.Repository.FeedbackRepository;

import java.time.Instant;

import static resumate.source.Service.AccountService.require;

/**
 * Nhận đánh giá của người dùng về kết quả AI và để quản trị viên xử lý.
 */
@Service
public class FeedbackService {

    private static final int PAGE_SIZE = 20;

    private final FeedbackRepository feedback;

    public FeedbackService(FeedbackRepository feedback) {
        this.feedback = feedback;
    }

    public void send(FeedbackFeature feature, boolean helpful, String message) {
        String text = clean(message);
        Feedback entry = new Feedback();
        entry.setCreatedAt(Instant.now());
        entry.setFeature(feature);
        entry.setHelpful(helpful);
        entry.setMessage(text);
        // Lời khen không kèm lời nhắn thì không có gì để xử lý.
        entry.setHandledAt(helpful && text == null ? entry.getCreatedAt() : null);
        feedback.save(entry);
    }

    public long waiting() {
        return feedback.countByHandledAtIsNull();
    }

    public Page<FeedbackItem> list(boolean handled, int page) {
        PageRequest request = PageRequest.of(Math.max(page, 0), PAGE_SIZE);
        return (handled ? feedback.findHandled(request)
                : feedback.findByHandledAtIsNullOrderByCreatedAtDescIdDesc(request)).map(FeedbackItem::of);
    }

    public void handle(Long id, boolean handled, String note) {
        Feedback entry = feedback.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Phản hồi không tồn tại hoặc đã bị xóa"));
        entry.setAdminNote(clean(note));
        entry.setHandledAt(handled ? Instant.now() : null);
        feedback.save(entry);
    }

    private static String clean(String text) {
        String value = text == null ? "" : text.strip();
        require(value.length() <= Feedback.MAX_TEXT_LENGTH, "Nội dung tối đa " + Feedback.MAX_TEXT_LENGTH + " ký tự");
        return value.isEmpty() ? null : value;
    }
}
