package resumate.source.Repository;

import org.springframework.stereotype.Repository;
import resumate.source.Model.InterviewOwner;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lưu các buổi phỏng vấn trong bộ nhớ (chưa dùng cơ sở dữ liệu).
 */
@Repository
public class InterviewSessionRepository {

    private final Map<String, InterviewSession> sessions = new ConcurrentHashMap<>();

    public InterviewSession save(InterviewSession session) {
        sessions.put(session.getId(), session);
        return session;
    }

    /**
     * Lưu nếu chưa có, trả về đối tượng đang nằm trong bộ nhớ.
     */
    public InterviewSession saveIfAbsent(InterviewSession session) {
        InterviewSession existing = sessions.putIfAbsent(session.getId(), session);
        return existing == null ? session : existing;
    }

    public List<InterviewSession> findAll() {
        return List.copyOf(sessions.values());
    }

    public void deleteById(String id) {
        sessions.remove(id);
    }

    /**
     * Cập nhật ID của HttpSession sở hữu (Spring Security đổi ID khi đăng nhập).
     */
    public void changeOwnerSession(String oldSessionId, String newSessionId) {
        sessions.values().stream()
                .filter(session -> oldSessionId.equals(session.getOwnerSessionId()))
                .forEach(session -> session.setOwnerSessionId(newSessionId));
    }

    public Optional<InterviewSession> findById(String id) {
        if (id == null) {
            return Optional.empty();
        }

        return Optional.ofNullable(sessions.get(id));
    }

    /**
     * Chỉ trả về buổi phỏng vấn nếu nó thuộc về người đang yêu cầu.
     */
    public Optional<InterviewSession> findOwned(String id, InterviewOwner owner) {
        return findById(id)
                .filter(owner::owns);
    }

    /**
     * Xóa các buổi phỏng vấn được tạo trước thời điểm cutoff (trừ buổi đang diễn ra), trả về số lượng đã xóa.
     */
    public int deleteCreatedBefore(Instant cutoff) {
        int before = sessions.size();
        sessions.values().removeIf(session -> session.getCreatedAt() != null
                && session.getCreatedAt().isBefore(cutoff)
                && session.getStatus() != InterviewStatus.IN_PROGRESS);
        return before - sessions.size();
    }

    public int count() {
        return sessions.size();
    }
}
