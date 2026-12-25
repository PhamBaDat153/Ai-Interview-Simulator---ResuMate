package resumate.source.DTO;

import resumate.source.Ultilities.Numbers;

/**
 * Một con số đầu trang quản trị kèm lời giải thích ngắn.
 */
public record Kpi(String label, String value, String note, Integer meter) {

    public Kpi(String label, String value, String note) {
        this(label, value, note, null);
    }

    public static Kpi count(String label, long now, long before) {
        return new Kpi(label, Numbers.count(now), change(now - before, before == 0, ""));
    }

    /**
     * Tỉ lệ chỉ được so với kỳ trước khi cả hai kỳ đủ số liệu.
     */
    public static Kpi share(String label, long part, long total, long partBefore, long totalBefore, String emptyNote) {
        if (total == 0) {
            return new Kpi(label, "Chưa có", emptyNote);
        }

        boolean comparable = total >= Numbers.MIN_FOR_PERCENT && totalBefore >= Numbers.MIN_FOR_PERCENT;
        double difference = Numbers.percent(part, total) - Numbers.percent(partBefore, totalBefore);
        return new Kpi(label, Numbers.share(part, total),
                comparable ? change(Math.round(difference), false, " điểm") : "chưa đủ số liệu để so sánh");
    }

    private static String change(long difference, boolean noBefore, String unit) {
        if (noBefore) {
            return "kỳ trước chưa có";
        }

        return difference == 0 ? "bằng kỳ trước"
                : (difference > 0 ? "tăng " : "giảm ") + Numbers.count(Math.abs(difference)) + unit + " so với kỳ trước";
    }
}
