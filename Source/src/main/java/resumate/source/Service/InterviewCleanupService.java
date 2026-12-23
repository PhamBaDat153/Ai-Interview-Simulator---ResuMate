package resumate.source.Service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import resumate.source.Repository.InterviewSessionRepository;

import java.time.Duration;
import java.time.Instant;

/**
 * Dọn định kỳ các buổi phỏng vấn trong bộ nhớ. Lịch sử trong cơ sở dữ liệu không bị ảnh hưởng.
 */
@Service
public class InterviewCleanupService {

    private static final Logger log = LoggerFactory.getLogger(InterviewCleanupService.class);

    private final InterviewSessionRepository repository;
    private final LiveInterviewSessionService sessionService;
    private final Duration maxAge;

    public InterviewCleanupService(InterviewSessionRepository repository,
                                   LiveInterviewSessionService sessionService,
                                   @Value("${resumate.cleanup.max-age:24h}") Duration maxAge) {
        this.repository = repository;
        this.sessionService = sessionService;
        this.maxAge = maxAge;
    }

    @Scheduled(initialDelayString = "${resumate.cleanup.interval:PT15M}",
            fixedDelayString = "${resumate.cleanup.interval:PT15M}")
    public void cleanUp() {
        // Buổi bị bỏ dở (đóng tab) được kết thúc và lưu vào lịch sử trước khi xóa.
        repository.findAll().forEach(sessionService::completeIfTimeUp);

        int removed = repository.deleteCreatedBefore(Instant.now().minus(maxAge));

        if (removed > 0) {
            log.info("Đã dọn {} buổi phỏng vấn cũ khỏi bộ nhớ", removed);
        }
    }
}
