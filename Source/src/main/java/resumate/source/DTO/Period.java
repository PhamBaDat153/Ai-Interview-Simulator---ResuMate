package resumate.source.DTO;

import resumate.source.Ultilities.VietnamTime;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Khoảng thời gian của biểu đồ quản trị, tính tới bây giờ theo ngày Việt Nam. Khoảng dài thì gộp theo tuần.
 */
public record Period(int days, Instant now) {

    public static final List<Integer> CHOICES = List.of(7, 14, 30, 91);
    private static final int DEFAULT_DAYS = 14;
    private static final int WEEK = 7;

    public Period {
        days = CHOICES.contains(days) ? days : DEFAULT_DAYS;
    }

    public static Period of(Integer days) {
        return new Period(days == null ? DEFAULT_DAYS : days, Instant.now());
    }

    /**
     * Một cột của biểu đồ.
     */
    public record Slot(String label, String title) {
    }

    public Instant from() {
        return firstDay().atStartOfDay(VietnamTime.ZONE).toInstant();
    }

    // Kỳ trước dài đúng bằng kỳ này, kể cả ngày hôm nay chưa hết.
    public Instant previousFrom() {
        return from().minus(Duration.ofDays(days));
    }

    public Instant previousTo() {
        return now.minus(Duration.ofDays(days));
    }

    public boolean byWeek() {
        return days > 31;
    }

    public int slotCount() {
        return days / step();
    }

    // Việt Nam không đổi giờ theo mùa nên ngày nào cũng dài 24 giờ.
    public int slotOf(Instant time) {
        return (int) (Duration.between(from(), time).toDays() / step());
    }

    public List<Slot> slots() {
        List<Slot> slots = new ArrayList<>();

        for (int i = 0; i < slotCount(); i++) {
            Instant start = from().plus(Duration.ofDays((long) i * step()));
            String label = VietnamTime.format(start, "dd/MM");
            slots.add(new Slot(label, byWeek()
                    ? label + " tới " + VietnamTime.format(start.plus(Duration.ofDays(WEEK - 1)), "dd/MM")
                    : VietnamTime.format(start, "dd/MM/yyyy")));
        }

        return slots;
    }

    public static String label(int days) {
        return days == 91 ? "13 tuần" : days + " ngày";
    }

    private int step() {
        return byWeek() ? WEEK : 1;
    }

    private LocalDate firstDay() {
        return now.atZone(VietnamTime.ZONE).toLocalDate().minusDays(days - 1);
    }
}
