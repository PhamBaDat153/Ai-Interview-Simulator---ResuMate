package resumate.source.DTO;

import java.util.List;

/**
 * Số liệu trang "AI và chi phí". priced: các thanh theo việc tính bằng tiền, nếu không thì bằng token.
 */
public record AiStats(List<Kpi> kpis, LineChart errors, LineChart waiting, boolean priced,
                      List<BarRow> tasks, List<BarRow> failures) {
}
