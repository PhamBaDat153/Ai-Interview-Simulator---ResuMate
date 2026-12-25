package resumate.source.Service;

import org.springframework.stereotype.Service;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.TooManyRequestsException;
import resumate.source.Ultilities.IpNetwork;
import resumate.source.Ultilities.SlidingWindow;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

/**
 * Giới hạn những việc tốn tiền, tốn GPU hoặc gửi email, để một người không tiêu hết phần của mọi người.
 * Người đã đăng nhập tính theo tài khoản, khách tính theo địa chỉ mạng.
 */
@Service
public class UsageLimits {

    // Đủ cho một lớp học cùng đăng ký qua một địa chỉ IP.
    static final int REGISTRATIONS_PER_HOUR = 50;

    static final int FEEDBACK_PER_HOUR = 20;

    private final SettingsService settings;
    private final SlidingWindow ai = hourly();
    private final SlidingWindow registrations = hourly();
    private final SlidingWindow feedback = hourly();

    public UsageLimits(SettingsService settings) {
        this.settings = settings;
    }

    /**
     * Đánh giá CV, tạo buổi phỏng vấn.
     */
    public void useAi(String ip) {
        Optional<Long> account = userId();
        String key = key(account, ip);
        int limit = account.isPresent() ? settings.aiAccountLimit() : settings.aiGuestLimit();

        if (limit == 0) {
            throw new TooManyRequestsException(account.isPresent() ? "Chức năng này đang tạm đóng" : "Hãy đăng nhập để dùng chức năng này");
        }

        if (!ai.tryAdd(key, limit)) {
            throw new TooManyRequestsException("Bạn đã dùng hết " + limit + " lượt AI trong một giờ. Lượt tiếp theo có sau "
                    + (ai.untilNext(key).toMinutes() + 1) + " phút."
                    + (account.isPresent() ? "" : " Đăng nhập để có lượt riêng của bạn."));
        }
    }

    public void register(String ip) {
        if (!registrations.tryAdd(IpNetwork.of(ip), REGISTRATIONS_PER_HOUR)) {
            throw new TooManyRequestsException("Có quá nhiều tài khoản được tạo từ mạng của bạn. Hãy thử lại sau một giờ.");
        }
    }

    public void sendFeedback(String ip) {
        if (!feedback.tryAdd(key(userId(), ip), FEEDBACK_PER_HOUR)) {
            throw new TooManyRequestsException("Bạn đã gửi nhiều phản hồi. Hãy thử lại sau một giờ.");
        }
    }

    private static SlidingWindow hourly() {
        return new SlidingWindow(Duration.ofHours(1), Clock.systemUTC());
    }

    private static Optional<Long> userId() {
        return AccountPrincipal.current().map(AccountPrincipal::getUserId);
    }

    private static String key(Optional<Long> account, String ip) {
        return account.map(id -> "account " + id).orElseGet(() -> IpNetwork.of(ip));
    }
}
