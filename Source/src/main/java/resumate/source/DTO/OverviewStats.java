package resumate.source.DTO;

import java.util.List;

public record OverviewStats(List<Kpi> kpis, ColumnChart usage, List<BarRow> funnel) {
}
