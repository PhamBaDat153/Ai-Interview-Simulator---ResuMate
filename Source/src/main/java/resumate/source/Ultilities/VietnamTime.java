package resumate.source.Ultilities;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Định dạng ngày giờ hiển thị theo giờ Việt Nam.
 */
public final class VietnamTime {

    private static final DateTimeFormatter FORMAT = DateTimeFormatter
            .ofPattern("HH:mm 'ngày' dd/MM/yyyy")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    private VietnamTime() {
    }

    public static String format(Instant instant) {
        return FORMAT.format(instant);
    }
}
