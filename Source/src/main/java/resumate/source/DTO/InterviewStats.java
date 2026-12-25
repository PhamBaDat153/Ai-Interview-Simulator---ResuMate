package resumate.source.DTO;

import java.util.List;

/**
 * Số liệu trang "Buổi tập".
 */
public record InterviewStats(List<Kpi> kpis, List<BarRow> funnel, ColumnChart stops, List<HeatRow> hours, boolean empty) {

    /**
     * Một ngày trong tuần; level từ 0 (không có) tới 4 (đông nhất).
     */
    public record HeatRow(String day, List<HeatCell> cells) {
    }

    public record HeatCell(int level, String tip, long count) {
    }
}
