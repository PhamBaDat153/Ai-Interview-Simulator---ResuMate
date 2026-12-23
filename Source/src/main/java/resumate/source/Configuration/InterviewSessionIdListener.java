package resumate.source.Configuration;

import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionIdListener;
import org.springframework.stereotype.Component;
import resumate.source.Repository.InterviewSessionRepository;

/**
 * Khi đăng nhập, Spring Security đổi ID của HttpSession. Cập nhật chủ sở hữu theo ID mới
 * để không mất buổi phỏng vấn đang làm.
 */
@Component
public class InterviewSessionIdListener implements HttpSessionIdListener {

    private final InterviewSessionRepository repository;

    public InterviewSessionIdListener(InterviewSessionRepository repository) {
        this.repository = repository;
    }

    @Override
    public void sessionIdChanged(HttpSessionEvent event, String oldSessionId) {
        repository.changeOwnerSession(oldSessionId, event.getSession().getId());
    }
}
