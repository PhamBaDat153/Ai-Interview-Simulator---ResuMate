package resumate.source.Service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import resumate.source.DTO.AuditBucket;
import resumate.source.DTO.AuditFilter;
import resumate.source.DTO.AuditItem;
import resumate.source.DTO.AuditView;
import resumate.source.Model.AuditAction;
import resumate.source.Model.AuditLog;
import resumate.source.Model.UserAccount;
import resumate.source.Repository.AuditLogRepository;
import resumate.source.Repository.UserAccountRepository;
import resumate.source.Ultilities.VietnamTime;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Nhật ký thao tác của mọi người dùng.
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private static final int PAGE_SIZE = 50;
    private static final int DAYS = 14;

    private final AuditLogRepository logs;
    private final UserAccountRepository users;

    public AuditService(AuditLogRepository logs, UserAccountRepository users) {
        this.logs = logs;
        this.users = users;
    }

    /**
     * Lỗi khi ghi nhật ký chỉ được ghi ra log để không làm hỏng thao tác của người dùng.
     */
    public void record(AuditAction action, Long userId, String detail, boolean success, String ipAddress) {
        try {
            AuditLog entry = new AuditLog();
            entry.setCreatedAt(Instant.now());
            entry.setAction(action);
            entry.setUserId(userId);
            entry.setUserEmail(userId == null ? null
                    : users.findById(userId).map(UserAccount::getEmail).orElse(null));
            entry.setDetail(shorten(detail));
            entry.setSuccess(success);
            entry.setIpAddress(ipAddress);
            logs.save(entry);
        } catch (RuntimeException exception) {
            log.error("Không ghi được nhật ký thao tác {}", action, exception);
        }
    }

    /**
     * Đăng nhập sai: gắn với tài khoản có email đó (nếu có).
     */
    public void recordFailedLogin(String email, String reason, String ipAddress) {
        String normalized = AccountService.normalizeEmail(email);
        Long userId = users.findByEmail(normalized).map(UserAccount::getId).orElse(null);
        // Không lưu nội dung đã nhập nếu không khớp tài khoản nào: người dùng có thể gõ nhầm mật khẩu vào ô email.
        record(AuditAction.LOGIN, userId, reason, false, ipAddress);
    }

    // ===================== Xem nhật ký =====================

    public AuditView view(AuditFilter filter, int page) {
        Instant from = start(filter);
        Instant to = from.plus(filter.day() == null ? Duration.ofDays(DAYS)
                : filter.hour() == null ? Duration.ofDays(1)
                : filter.minute() == null ? Duration.ofHours(1)
                : Duration.ofMinutes(1));

        Page<AuditLog> result = logs.search(from, to, filter.user(), filter.action(),
                PageRequest.of(Math.max(page, 0), PAGE_SIZE));

        return new AuditView(chartTitle(filter), buckets(filter),
                result.map(AuditItem::of).getContent(),
                result.getTotalElements(), result.getNumber(), result.getTotalPages());
    }

    public List<AuditItem> latest() {
        return logs.findTop10ByOrderByCreatedAtDescIdDesc().stream().map(AuditItem::of).toList();
    }

    public List<AuditItem> latestOf(Long userId) {
        return logs.findTop10ByUserIdOrderByCreatedAtDescIdDesc(userId).stream().map(AuditItem::of).toList();
    }

    /**
     * Chưa chọn ngày: 14 ngày gần nhất. Đã chọn ngày: 24 giờ. Đã chọn giờ: 60 phút.
     * Việt Nam không đổi giờ theo mùa nên các khoảng luôn dài bằng nhau.
     */
    private List<AuditBucket> buckets(AuditFilter filter) {
        boolean byDay = filter.day() == null;
        boolean byHour = !byDay && filter.hour() == null;
        int size = byDay ? DAYS : byHour ? 24 : 60;
        Duration step = byDay ? Duration.ofDays(1) : byHour ? Duration.ofHours(1) : Duration.ofMinutes(1);
        Instant from = start(filter.at(filter.day(), filter.hour(), null));

        long[] counts = new long[size];
        for (Instant time : logs.times(from, from.plus(step.multipliedBy(size)), filter.user(), filter.action())) {
            counts[(int) Duration.between(from, time).dividedBy(step)]++;
        }

        long max = Math.max(1, Arrays.stream(counts).max().orElse(1));
        List<AuditBucket> buckets = new ArrayList<>();

        for (int i = 0; i < size; i++) {
            LocalDate day = byDay ? from.atZone(VietnamTime.ZONE).toLocalDate().plusDays(i) : filter.day();
            Instant time = from.plus(step.multipliedBy(i));
            AuditFilter target = byDay ? filter.at(day, null, null)
                    : byHour ? filter.at(day, i, null)
                    : filter.at(day, filter.hour(), i);

            buckets.add(new AuditBucket(
                    byDay ? VietnamTime.format(time, "dd/MM") : String.valueOf(i),
                    VietnamTime.format(time, byDay ? "dd/MM/yyyy" : byHour ? "H 'giờ'" : "HH:mm"),
                    counts[i],
                    // Khoảng có thao tác luôn cao ít nhất 3% để còn nhìn thấy.
                    counts[i] == 0 ? 0 : Math.max(3, Math.round(100.0 * counts[i] / max)),
                    !byDay && !byHour && filter.minute() != null && filter.minute() == i,
                    target.url()));
        }

        return buckets;
    }

    private static String chartTitle(AuditFilter filter) {
        if (filter.day() == null) {
            return "Số thao tác theo ngày, " + DAYS + " ngày gần nhất";
        }

        String day = VietnamTime.format(start(filter), "dd/MM/yyyy");
        return filter.hour() == null
                ? "Số thao tác theo giờ, ngày " + day
                : "Số thao tác theo phút, lúc " + filter.hour() + " giờ ngày " + day;
    }

    private static Instant start(AuditFilter filter) {
        LocalDate day = filter.day() == null
                ? LocalDate.now(VietnamTime.ZONE).minusDays(DAYS - 1)
                : filter.day();

        return day.atTime(filter.hour() == null ? 0 : filter.hour(), filter.minute() == null ? 0 : filter.minute())
                .atZone(VietnamTime.ZONE).toInstant();
    }

    private static String shorten(String detail) {
        if (detail == null || detail.isBlank()) {
            return null;
        }

        return detail.length() <= AuditLog.MAX_DETAIL_LENGTH
                ? detail
                : detail.substring(0, AuditLog.MAX_DETAIL_LENGTH - 3) + "...";
    }
}
