package resumate.source.Service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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

    static final int SEARCHES_PER_MINUTE = 120;
    // Đủ cho một lớp học cùng đăng ký qua một địa chỉ IP.
    static final int REGISTRATIONS_PER_HOUR = 50;

    private final int aiPerAccount;
    private final int aiPerGuest;
    private final SlidingWindow ai;
    private final SlidingWindow searches;
    private final SlidingWindow registrations;

    @Autowired
    public UsageLimits(@Value("${resumate.limits.ai-account:30}") int aiPerAccount,
                       @Value("${resumate.limits.ai-guest:20}") int aiPerGuest) {
        this(aiPerAccount, aiPerGuest, Clock.systemUTC());
    }

    UsageLimits(int aiPerAccount, int aiPerGuest, Clock clock) {
        this.aiPerAccount = aiPerAccount;
        this.aiPerGuest = aiPerGuest;
        this.ai = new SlidingWindow(Duration.ofHours(1), clock);
        this.searches = new SlidingWindow(Duration.ofMinutes(1), clock);
        this.registrations = new SlidingWindow(Duration.ofHours(1), clock);
    }

    /**
     * Đánh giá CV, tạo buổi phỏng vấn, gợi ý việc, tách yêu cầu của tin tuyển dụng.
     */
    public void useAi(String ip) {
        Optional<Long> account = userId();
        String key = key(account, ip);
        int limit = account.isPresent() ? aiPerAccount : aiPerGuest;

        if (limit == 0) {
            throw new TooManyRequestsException(account.isPresent() ? "Chức năng này đang tạm đóng" : "Hãy đăng nhập để dùng chức năng này");
        }

        if (!ai.tryAdd(key, limit)) {
            throw new TooManyRequestsException("Bạn đã dùng hết " + limit + " lượt AI trong một giờ. Lượt tiếp theo có sau "
                    + (ai.untilNext(key).toMinutes() + 1) + " phút."
                    + (account.isPresent() ? "" : " Đăng nhập để có lượt riêng của bạn."));
        }
    }

    public void search(String ip) {
        if (!searches.tryAdd(key(userId(), ip), SEARCHES_PER_MINUTE)) {
            throw new TooManyRequestsException("Bạn tìm kiếm quá nhanh. Hãy chờ một phút rồi thử lại.");
        }
    }

    public void register(String ip) {
        if (!registrations.tryAdd(IpNetwork.of(ip), REGISTRATIONS_PER_HOUR)) {
            throw new TooManyRequestsException("Có quá nhiều tài khoản được tạo từ mạng của bạn. Hãy thử lại sau một giờ.");
        }
    }

    private static Optional<Long> userId() {
        return AccountPrincipal.current().map(AccountPrincipal::getUserId);
    }

    private static String key(Optional<Long> account, String ip) {
        return account.map(id -> "account " + id).orElseGet(() -> IpNetwork.of(ip));
    }
}
