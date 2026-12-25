package resumate.source.DTO;

import resumate.source.Ultilities.Numbers;

import java.util.ArrayList;
import java.util.List;

/**
 * Biểu đồ đường. Khoảng không có số liệu thì đường bị ngắt, không vẽ thành 0.
 */
public record LineChart(List<Line> lines, List<Point> points, String top, String half, String unit,
                        String limitHeight, String limitText, boolean empty) {

    /**
     * path: đường vẽ trong khung SVG 100 x 100.
     */
    public record Line(String name, String path, List<Dot> dots) {
    }

    public record Dot(String left, String bottom) {
    }

    public record Point(String label, String title, String tip, List<String> values) {
    }

    /**
     * @param values values[đường][điểm], null là không có số liệu
     * @param limit  vạch ngưỡng, null là không vẽ
     */
    public static LineChart of(List<String> names, List<Period.Slot> slots, Double[][] values, List<String> notes,
                               String unit, Integer limit, String limitName) {
        double max = limit == null ? 0 : limit;
        boolean empty = true;

        for (Double[] line : values) {
            for (Double value : line) {
                if (value != null) {
                    max = Math.max(max, value);
                    empty = false;
                }
            }
        }

        // Phần trăm không vượt quá 100.
        double top = "%".equals(unit) ? Math.min(100, Numbers.axisTop(max)) : Numbers.axisTop(max);
        List<Line> lines = new ArrayList<>();

        for (int l = 0; l < names.size(); l++) {
            StringBuilder path = new StringBuilder();
            List<Dot> dots = new ArrayList<>();

            for (int i = 0; i < slots.size(); i++) {
                Double value = values[l][i];

                if (value == null) {
                    continue;
                }

                double x = (i + 0.5) * 100 / slots.size();
                double y = 100 * value / top;
                path.append(i > 0 && values[l][i - 1] != null ? 'L' : 'M')
                        .append(Numbers.css(x)).append(' ').append(Numbers.css(100 - y));
                dots.add(new Dot(Numbers.css(x), Numbers.css(y)));
            }

            lines.add(new Line(names.get(l), path.toString(), dots));
        }

        List<Point> points = new ArrayList<>();

        for (int i = 0; i < slots.size(); i++) {
            List<String> texts = new ArrayList<>();
            List<String> parts = new ArrayList<>();

            for (int l = 0; l < names.size(); l++) {
                String text = values[l][i] == null ? "" : Numbers.decimal(values[l][i], 1) + ("%".equals(unit) ? "%" : " " + unit);
                texts.add(text);

                if (!text.isEmpty()) {
                    parts.add(names.size() == 1 ? text : names.get(l) + " " + text);
                }
            }

            String tip = parts.isEmpty() ? "chưa có số liệu" : String.join(", ", parts) + notes.get(i);
            points.add(new Point(slots.get(i).label(), slots.get(i).title(), slots.get(i).title() + ": " + tip, texts));
        }

        return new LineChart(lines, points, Numbers.decimal(top, 1), Numbers.decimal(top / 2, 1), unit,
                limit == null ? null : Numbers.css(100.0 * limit / top),
                limit == null ? null : limitName + " " + limit + unit, empty);
    }
}
