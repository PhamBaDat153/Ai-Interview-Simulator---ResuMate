package resumate.source.Service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import resumate.source.DTO.CvEvaluationHistoryItem;
import resumate.source.DTO.EvaluationRequest;
import resumate.source.DTO.EvaluationResponse;
import resumate.source.DTO.InterviewHistoryItem;
import resumate.source.Model.CvEvaluationRecord;
import resumate.source.Model.InterviewRecord;
import resumate.source.Model.InterviewSession;
import resumate.source.Repository.CvEvaluationRecordRepository;
import resumate.source.Repository.InterviewRecordRepository;
import resumate.source.Repository.InterviewSessionRepository;
import resumate.source.Repository.UserAccountRepository;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Lịch sử đánh giá CV và phỏng vấn của người dùng đã đăng nhập.
 * Lỗi khi lưu chỉ được ghi log để không làm mất kết quả đang hiển thị cho người dùng.
 */
@Service
public class HistoryService {

    private static final Logger log = LoggerFactory.getLogger(HistoryService.class);

    private static final int MAX_LABEL_LENGTH = 120;

    private final InterviewRecordRepository interviewRecords;
    private final CvEvaluationRecordRepository evaluationRecords;
    private final UserAccountRepository users;
    private final InterviewSessionRepository sessions;
    private final InterviewStatService stats;
    private final JsonMapper mapper;

    public HistoryService(InterviewRecordRepository interviewRecords,
                          CvEvaluationRecordRepository evaluationRecords,
                          UserAccountRepository users,
                          InterviewSessionRepository sessions,
                          InterviewStatService stats,
                          JsonMapper mapper) {
        this.interviewRecords = interviewRecords;
        this.evaluationRecords = evaluationRecords;
        this.users = users;
        this.sessions = sessions;
        this.stats = stats;
        this.mapper = mapper;
    }

    // ===================== Phỏng vấn =====================

    /**
     * Lưu (hoặc cập nhật) buổi phỏng vấn đã kết thúc. Bỏ qua buổi của khách, buổi chưa bắt đầu
     * và buổi người dùng vừa xóa khỏi lịch sử.
     */
    public void saveInterview(InterviewSession session) {
        synchronized (session) {
            stats.ended(session);

            if (session.getOwnerUserId() == null
                    || session.getStartedAt() == null
                    || !LiveInterviewRules.isEnded(session)
                    || sessions.findById(session.getId()).isEmpty()) {
                return;
            }

            try {
                InterviewRecord record = new InterviewRecord();
                record.setId(session.getId());
                record.setUser(users.getReferenceById(session.getOwnerUserId()));
                record.setPosition(shorten(session.getPlan().getPosition()));
                record.setDetail(session.getConfig().getLevel().getLabel()
                        + ", " + session.getConfig().getInterviewType().getLabel());
                record.setScore(session.getReport() == null ? null : session.getReport().getOverallScore());
                record.setStyle(session.getConfig().getStyle());
                record.setCreatedAt(session.getStartedAt());
                record.setSnapshot(mapper.writeValueAsString(session));
                interviewRecords.save(record);
            } catch (RuntimeException exception) {
                log.error("Không lưu được buổi phỏng vấn {} vào lịch sử", session.getId(), exception);
            }
        }
    }

    /**
     * Đọc lại buổi phỏng vấn từ lịch sử (đã bị dọn khỏi bộ nhớ hoặc máy chủ đã khởi động lại).
     */
    public Optional<InterviewSession> restoreInterview(String id, Long userId) {
        if (userId == null) {
            return Optional.empty();
        }

        return interviewRecords.findByIdAndUserId(id, userId)
                .map(record -> sessions.saveIfAbsent(
                        mapper.readValue(record.getSnapshot(), InterviewSession.class)));
    }

    /**
     * Gắn các buổi phỏng vấn làm lúc chưa đăng nhập (cùng trình duyệt) vào tài khoản vừa đăng nhập.
     */
    public void claimGuestInterviews(String httpSessionId, Long userId) {
        for (InterviewSession session : sessions.findAll()) {
            if (session.getOwnerUserId() == null && httpSessionId.equals(session.getOwnerSessionId())) {
                session.setOwnerUserId(userId);
                saveInterview(session);
            }
        }
    }

    public List<InterviewHistoryItem> interviews(Long userId) {
        return interviewRecords.findByUserIdOrderByCreatedAtDesc(userId);
    }

    public void deleteInterview(String id, Long userId) {
        // Xóa khỏi bộ nhớ trước để không bị lưu lại vào lịch sử.
        if (interviewRecords.findByIdAndUserId(id, userId).isPresent()) {
            sessions.deleteById(id);
            interviewRecords.deleteByIdAndUserId(id, userId);
        }
    }

    // ===================== Đánh giá CV =====================

    public void saveEvaluation(Long userId, EvaluationRequest request, EvaluationResponse result) {
        try {
            CvEvaluationRecord record = new CvEvaluationRecord();
            record.setId(UUID.randomUUID().toString());
            record.setUser(users.getReferenceById(userId));
            record.setTitle(label(request.getJdText(), request.getJdFile(), "Mô tả công việc"));
            // Không lấy nội dung CV làm nhãn vì dòng đầu thường là tên, số điện thoại.
            record.setDetail(hasText(request.getCvText())
                    ? "CV dán trực tiếp"
                    : label(null, request.getCvFile(), "CV"));
            record.setScore(result.getEvaluationScore());
            record.setCreatedAt(Instant.now());
            record.setResult(mapper.writeValueAsString(result));
            evaluationRecords.save(record);
        } catch (RuntimeException exception) {
            log.error("Không lưu được kết quả đánh giá CV vào lịch sử", exception);
        }
    }

    public Optional<CvEvaluationRecord> findEvaluation(String id, Long userId) {
        return evaluationRecords.findByIdAndUserId(id, userId);
    }

    public EvaluationResponse readResult(CvEvaluationRecord record) {
        return mapper.readValue(record.getResult(), EvaluationResponse.class);
    }

    public List<CvEvaluationHistoryItem> evaluations(Long userId) {
        return evaluationRecords.findByUserIdOrderByCreatedAtDesc(userId);
    }

    public void deleteEvaluation(String id, Long userId) {
        evaluationRecords.deleteByIdAndUserId(id, userId);
    }

    /**
     * Nhãn ngắn cho tài liệu: dòng đầu tiên của văn bản, hoặc tên file (cùng thứ tự ưu tiên khi đánh giá).
     */
    private String label(String text, MultipartFile file, String fallback) {
        if (hasText(text)) {
            return shorten(text.strip().lines().findFirst().orElse(fallback));
        }

        return file != null && hasText(file.getOriginalFilename())
                ? shorten(file.getOriginalFilename())
                : fallback;
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String shorten(String value) {
        String text = value.strip();
        return text.length() <= MAX_LABEL_LENGTH ? text : text.substring(0, MAX_LABEL_LENGTH - 3) + "...";
    }
}
