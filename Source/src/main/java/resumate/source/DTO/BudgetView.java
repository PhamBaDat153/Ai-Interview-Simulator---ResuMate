package resumate.source.DTO;

import resumate.source.Ultilities.Numbers;

/**
 * Chi phí AI ước tính của tháng này. percent là null khi chưa đặt ngân sách.
 */
public record BudgetView(boolean priced, double spent, double budget, Integer percent) {

    public Kpi kpi() {
        if (!priced) {
            return new Kpi("Chi phí tháng này", "Chưa tính", "cần nhập đơn giá ở trang AI");
        }

        return percent == null
                ? new Kpi("Chi phí tháng này", Numbers.usd(spent), "ước tính, chưa đặt ngân sách")
                : new Kpi("Ngân sách tháng này", percent + "%",
                        Numbers.usd(spent) + " trên " + Numbers.usd(budget), Math.min(100, percent));
    }
}
