package resumate.source.Ultilities;

import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.Locale;

/**
 * Viết số theo cách của Việt Nam cho các trang quản trị.
 */
public final class Numbers {

    // Dưới mức này phần trăm dễ gây hiểu nhầm nên chỉ hiện số đếm.
    public static final int MIN_FOR_PERCENT = 20;

    private static final Locale VIETNAM = Locale.of("vi", "VN");

    private Numbers() {
    }

    public static String count(long value) {
        return decimal(value, 0);
    }

    /**
     * Số lớn viết gọn cho vừa một ô: 2,03 triệu.
     */
    public static String compact(long value) {
        return value < 1_000_000 ? count(value) : decimal(value / 1_000_000.0, 2) + " triệu";
    }

    public static String decimal(double value, int digits) {
        NumberFormat format = NumberFormat.getInstance(VIETNAM);
        format.setMaximumFractionDigits(digits);
        format.setRoundingMode(RoundingMode.HALF_UP);
        return format.format(value);
    }

    public static double percent(long part, long total) {
        return total == 0 ? 0 : 100.0 * part / total;
    }

    /**
     * "25%", hoặc "3/12" khi còn ít số liệu.
     */
    public static String share(long part, long total) {
        return total >= MIN_FOR_PERCENT
                ? decimal(percent(part, total), 1) + "%"
                : count(part) + "/" + count(total);
    }

    public static String usd(double value) {
        return decimal(value, value > 0 && value < 1 ? 4 : 2) + " USD";
    }

    public static String seconds(double value) {
        return decimal(value, 1) + " giây";
    }

    /**
     * Số viết trong CSS và SVG, luôn dùng dấu chấm.
     */
    public static String css(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    /**
     * Mốc trên cùng của trục: số tròn nhỏ nhất không thấp hơn giá trị lớn nhất, chia đôi vẫn là số gọn.
     */
    public static double axisTop(double max) {
        if (max <= 0) {
            return 2;
        }

        double unit = Math.pow(10, Math.floor(Math.log10(max)));

        for (int step : new int[]{2, 4, 6, 8, 10}) {
            if (step * unit >= max - 1e-9) {
                return step * unit;
            }
        }

        return 20 * unit;
    }
}
