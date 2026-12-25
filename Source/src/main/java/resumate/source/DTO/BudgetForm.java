package resumate.source.DTO;

import java.math.BigDecimal;

/**
 * Ngân sách và đơn giá AI, tính bằng USD. Đơn giá token tính cho một triệu token. 0 là chưa đặt.
 */
public record BudgetForm(BigDecimal monthlyBudget, BigDecimal inputPrice, BigDecimal outputPrice,
                         BigDecimal voiceMinutePrice, Integer errorAlertPercent) {
}
