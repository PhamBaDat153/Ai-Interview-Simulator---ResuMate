package resumate.source.DTO;

import resumate.source.Ultilities.Numbers;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;

/**
 * Biểu đồ cột, mỗi cột gồm một hoặc nhiều nhóm chồng lên nhau.
 */
public record ColumnChart(List<Series> series, List<Column> columns, String top, String half, boolean empty) {

    public record Series(String name, String total) {
    }

    /**
     * heights: chiều cao từng nhóm, tính bằng phần trăm của trục.
     */
    public record Column(String label, String title, String tip, List<String> values, List<String> heights) {
    }

    /**
     * @param counts counts[nhóm][cột]
     * @param unit   tên của thứ được đếm, dùng khi chỉ có một nhóm
     */
    public static ColumnChart of(List<String> names, List<Period.Slot> slots, long[][] counts, String unit) {
        long max = 0;

        for (int i = 0; i < slots.size(); i++) {
            max = Math.max(max, total(counts, i));
        }

        double top = Numbers.axisTop(max);
        List<Series> series = new ArrayList<>();

        for (int s = 0; s < names.size(); s++) {
            series.add(new Series(names.get(s), Numbers.count(LongStream.of(counts[s]).sum())));
        }

        List<Column> columns = new ArrayList<>();

        for (int i = 0; i < slots.size(); i++) {
            List<String> values = new ArrayList<>();
            List<String> heights = new ArrayList<>();
            List<String> parts = new ArrayList<>();

            for (int s = 0; s < names.size(); s++) {
                long value = counts[s][i];
                values.add(Numbers.count(value));
                heights.add(value == 0 ? "0" : Numbers.css(100.0 * value / top));
                parts.add(names.size() == 1 ? Numbers.count(value) + " " + unit : names.get(s) + " " + Numbers.count(value));
            }

            columns.add(new Column(slots.get(i).label(), slots.get(i).title(),
                    slots.get(i).title() + ": " + String.join(", ", parts), values, heights));
        }

        return new ColumnChart(series, columns, Numbers.decimal(top, 1), Numbers.decimal(top / 2, 1), max == 0);
    }

    private static long total(long[][] counts, int column) {
        long total = 0;

        for (long[] series : counts) {
            total += series[column];
        }

        return total;
    }
}
