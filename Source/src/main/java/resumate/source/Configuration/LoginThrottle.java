package resumate.source.Configuration;

import resumate.source.Ultilities.IpNetwork;
import resumate.source.Ultilities.SlidingWindow;

import java.time.Clock;
import java.time.Duration;
import java.util.Locale;

/**
 * Chặn dò mật khẩu: tối đa 5 lần sai trong 15 phút cho mỗi cặp email và địa chỉ mạng.
 * Tính theo cặp chứ không theo email, để người khác không cố tình khóa được tài khoản của bạn.
 */
public class LoginThrottle {

    static final int MAX_FAILURES = 5;
    static final Duration WINDOW = Duration.ofMinutes(15);

    private final SlidingWindow failures;

    public LoginThrottle(Clock clock) {
        this.failures = new SlidingWindow(WINDOW, clock);
    }

    public boolean isBlocked(String email, String ip) {
        return failures.count(key(email, ip)) >= MAX_FAILURES;
    }

    public void failed(String email, String ip) {
        failures.add(key(email, ip));
    }

    public void succeeded(String email, String ip) {
        failures.clear(key(email, ip));
    }

    private static String key(String email, String ip) {
        return (email == null ? "" : email.trim().toLowerCase(Locale.ROOT)) + "|" + IpNetwork.of(ip);
    }
}
