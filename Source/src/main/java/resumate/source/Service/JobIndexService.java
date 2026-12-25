package resumate.source.Service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import resumate.source.DTO.JobIndexDocument;
import resumate.source.DTO.MlIndexStats;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.JobPosting;
import resumate.source.Model.OutboxEvent;
import resumate.source.Model.OutboxStatus;
import resumate.source.Repository.JobPostingRepository;
import resumate.source.Repository.OutboxEventRepository;
import resumate.source.Service.ml.MlClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Giữ chỉ mục tìm kiếm của dịch vụ ML khớp với cơ sở dữ liệu.
 * Thay đổi được ghi vào outbox cùng transaction rồi gửi dần; cứ vài phút lại đối chiếu toàn bộ một lần
 * và dựng lại chỉ mục nếu lệch (ví dụ dịch vụ ML vừa được cài lại).
 */
@Service
public class JobIndexService {

    private static final Logger log = LoggerFactory.getLogger(JobIndexService.class);

    static final int MAX_ATTEMPTS = 8;
    private static final Duration FIRST_DELAY = Duration.ofSeconds(5);
    private static final Duration KEEP_DONE = Duration.ofDays(7);

    private final OutboxEventRepository events;
    private final JobPostingRepository jobs;
    private final MlClient mlClient;
    private final TransactionTemplate transaction;

    public JobIndexService(OutboxEventRepository events, JobPostingRepository jobs, MlClient mlClient,
                           PlatformTransactionManager transactionManager) {
        this.events = events;
        this.jobs = jobs;
        this.mlClient = mlClient;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public record State(MlIndexStats stats, long activeJobs, boolean inSync, long pending, long dead,
                        List<OutboxEvent> failures) {
    }

    /**
     * Phải gọi trong transaction đang sửa tin, để không bao giờ sửa tin mà quên báo cho chỉ mục.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(Long jobId) {
        OutboxEvent event = new OutboxEvent();
        event.setJobId(jobId);
        event.setCreatedAt(Instant.now());
        event.setNextAttemptAt(event.getCreatedAt());
        events.save(event);
    }

    @Scheduled(initialDelayString = "${resumate.index.delivery-interval:PT5S}",
            fixedDelayString = "${resumate.index.delivery-interval:PT5S}")
    public void deliver() {
        Set<Long> sent = new HashSet<>();

        for (OutboxEvent event : events.findTop20ByStatusAndNextAttemptAtLessThanEqualOrderByIdAsc(
                OutboxStatus.PENDING, Instant.now())) {
            try {
                // Nhiều thay đổi của cùng một tin chỉ cần gửi trạng thái mới nhất một lần.
                if (!sent.contains(event.getJobId())) {
                    send(event.getJobId());
                    sent.add(event.getJobId());
                }

                event.setStatus(OutboxStatus.DONE);
                event.setLastError(null);
            } catch (AiServiceException | IllegalArgumentException exception) {
                postpone(event, exception.getMessage());
            }

            events.save(event);
        }
    }

    private void send(Long jobId) {
        JobIndexDocument document = transaction.execute(status -> jobs.findById(jobId)
                .filter(job -> job.isActive(Instant.now()))
                .map(JobIndexService::document)
                .orElse(null));

        if (document == null) {
            mlClient.delete(jobId.toString());
        } else {
            mlClient.upsert(document);
        }
    }

    private void postpone(OutboxEvent event, String error) {
        event.setAttempts(event.getAttempts() + 1);
        event.setLastError(error);

        if (event.getAttempts() >= MAX_ATTEMPTS) {
            event.setStatus(OutboxStatus.DEAD);
            log.error("Bỏ cuộc sau {} lần gửi tin {} sang chỉ mục tìm kiếm", MAX_ATTEMPTS, event.getJobId());
        } else {
            event.setNextAttemptAt(Instant.now().plus(FIRST_DELAY.multipliedBy(1L << (event.getAttempts() - 1))));
        }
    }

    /**
     * Đối chiếu định kỳ, nhờ vậy dịch vụ ML khởi động lại với chỉ mục cũ thì tin mới cũng chỉ vắng mặt khoảng một phút.
     * Đang có thay đổi chờ gửi thì để outbox làm việc trước.
     */
    @Scheduled(initialDelayString = "${resumate.index.reconcile-delay:PT10S}",
            fixedDelayString = "${resumate.index.reconcile-interval:PT1M}")
    public void reconcile() {
        try {
            if (events.countByStatus(OutboxStatus.PENDING) == 0 && !inSync(mlClient.stats())) {
                log.info("Chỉ mục tìm kiếm lệch với cơ sở dữ liệu, đang dựng lại");
                rebuild();
            }

            events.removeDoneBefore(Instant.now().minus(KEEP_DONE));
        } catch (AiServiceException exception) {
            log.debug("Chưa đối chiếu được chỉ mục tìm kiếm: {}", exception.getMessage());
        }
    }

    public int rebuild() {
        Instant startedAt = Instant.now();
        List<JobIndexDocument> documents = transaction.execute(status ->
                jobs.findActive(startedAt).stream().map(JobIndexService::document).toList());

        mlClient.rebuild(documents);
        events.removeCreatedBefore(startedAt);
        return documents.size();
    }

    public int retryFailed() {
        return events.retryDead(Instant.now());
    }

    public State state() {
        MlIndexStats stats = null;

        try {
            stats = mlClient.stats();
        } catch (AiServiceException exception) {
            // Trang quản trị vẫn mở được và báo là dịch vụ không phản hồi.
        }

        return new State(stats, jobs.countActive(Instant.now()), stats != null && inSync(stats),
                events.countByStatus(OutboxStatus.PENDING), events.countByStatus(OutboxStatus.DEAD),
                events.findTop20ByStatusOrderByIdDesc(OutboxStatus.DEAD));
    }

    private boolean inSync(MlIndexStats stats) {
        List<JobPostingRepository.Version> versions = jobs.activeVersions(Instant.now());
        return stats.total() == versions.size() && checksum(versions).equals(stats.checksum());
    }

    /**
     * Cùng cách tính với ml/retrieval/index.py: SHA-256 của các dòng "mã|thời điểm sửa" xếp theo chữ cái.
     */
    static String checksum(List<JobPostingRepository.Version> versions) {
        String lines = versions.stream()
                .map(version -> version.getId() + "|" + timestamp(version.getUpdatedAt()))
                .sorted()
                .collect(Collectors.joining("\n"));

        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(lines.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    static JobIndexDocument document(JobPosting job) {
        return new JobIndexDocument(job.getId().toString(), job.getTitle(), job.getCompanyName(), job.getLocation(),
                job.getLevel().name(), job.getLanguage().name().toLowerCase(), job.getSalaryMin(), job.getSalaryMax(),
                job.getDescription(),
                job.getRequirements().stream()
                        .map(item -> new JobIndexDocument.Requirement(item.getKind().name(), item.getText()))
                        .toList(),
                job.getSource().name(), true, job.getExpiresAt().toString(), timestamp(job.getUpdatedAt()));
    }

    private static String timestamp(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MILLIS).toString();
    }
}
