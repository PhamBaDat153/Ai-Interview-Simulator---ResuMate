package resumate.source.Ultilities;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Định dạng ngày giờ hiển thị theo giờ Việt Nam.
 */
public final class VietnamTime {

    public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private VietnamTime() {
    }

    public static String format(Instant instant) {
        return format(instant, "HH:mm 'ngày' dd/MM/yyyy");
    }

    public static String format(Instant instant, String pattern) {
        return DateTimeFormatter.ofPattern(pattern).withZone(ZONE).format(instant);
    }
}
