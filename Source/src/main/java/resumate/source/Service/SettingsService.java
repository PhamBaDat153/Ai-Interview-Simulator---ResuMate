package resumate.source.Service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import resumate.source.DTO.BudgetForm;
import resumate.source.DTO.SystemSettingsForm;
import resumate.source.Model.AppSetting;
import resumate.source.Model.SettingKey;
import resumate.source.Repository.AppSettingRepository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static resumate.source.Service.AccountService.require;

/**
 * Cài đặt đổi được trên trang quản trị, có hiệu lực ngay. Chưa đổi thì dùng giá trị trong cấu hình.
 * Giữ một bản trong bộ nhớ vì hầu như trang nào cũng đọc.
 */
@Service
public class SettingsService {

    private static final int MAX_LIMIT = 1_000;
    private static final BigDecimal MAX_MONEY = new BigDecimal("1000000");

    private final AppSettingRepository repository;
    private final Map<SettingKey, String> defaults = new EnumMap<>(SettingKey.class);
    private volatile Map<SettingKey, String> saved = Map.of();

    public SettingsService(AppSettingRepository repository,
                           @Value("${resumate.limits.ai-account:30}") int aiPerAccount,
                           @Value("${resumate.limits.ai-guest:20}") int aiPerGuest) {
        this.repository = repository;
        defaults.put(SettingKey.AI_ACCOUNT_LIMIT, String.valueOf(aiPerAccount));
        defaults.put(SettingKey.AI_GUEST_LIMIT, String.valueOf(aiPerGuest));
        defaults.put(SettingKey.VOICE_ENABLED, "true");
        defaults.put(SettingKey.COACHING_ENABLED, "true");
        defaults.put(SettingKey.SITE_NOTICE, "");
        defaults.put(SettingKey.MONTHLY_BUDGET, "0");
        defaults.put(SettingKey.INPUT_PRICE, "0");
        defaults.put(SettingKey.OUTPUT_PRICE, "0");
        defaults.put(SettingKey.VOICE_MINUTE_PRICE, "0");
        defaults.put(SettingKey.ERROR_ALERT_PERCENT, "5");
        reload();
    }

    // ===================== Đọc =====================

    public int aiAccountLimit() {
        return number(SettingKey.AI_ACCOUNT_LIMIT);
    }

    public int aiGuestLimit() {
        return number(SettingKey.AI_GUEST_LIMIT);
    }

    public boolean isVoiceEnabled() {
        return Boolean.parseBoolean(value(SettingKey.VOICE_ENABLED));
    }

    public boolean isCoachingEnabled() {
        return Boolean.parseBoolean(value(SettingKey.COACHING_ENABLED));
    }

    public String siteNotice() {
        return value(SettingKey.SITE_NOTICE);
    }

    public int errorAlertPercent() {
        return number(SettingKey.ERROR_ALERT_PERCENT);
    }

    public SystemSettingsForm system() {
        return new SystemSettingsForm(aiAccountLimit(), aiGuestLimit(), isVoiceEnabled(), isCoachingEnabled(), siteNotice());
    }

    public BudgetForm budget() {
        return new BudgetForm(money(SettingKey.MONTHLY_BUDGET), money(SettingKey.INPUT_PRICE),
                money(SettingKey.OUTPUT_PRICE), money(SettingKey.VOICE_MINUTE_PRICE), errorAlertPercent());
    }

    // ===================== Lưu =====================

    /**
     * @return những gì đã đổi kèm giá trị cũ và mới, để ghi nhật ký; rỗng nếu không đổi gì
     */
    public String saveSystem(SystemSettingsForm form) {
        requireBetween(form.aiAccountLimit(), 0, MAX_LIMIT, SettingKey.AI_ACCOUNT_LIMIT);
        requireBetween(form.aiGuestLimit(), 0, MAX_LIMIT, SettingKey.AI_GUEST_LIMIT);
        String notice = form.siteNotice() == null ? "" : form.siteNotice().strip().replaceAll("\\s+", " ");
        require(notice.length() <= AppSetting.MAX_VALUE_LENGTH,
                "Thông báo tối đa " + AppSetting.MAX_VALUE_LENGTH + " ký tự");

        return save(Map.of(
                SettingKey.AI_ACCOUNT_LIMIT, form.aiAccountLimit().toString(),
                SettingKey.AI_GUEST_LIMIT, form.aiGuestLimit().toString(),
                SettingKey.VOICE_ENABLED, String.valueOf(form.voiceEnabled()),
                SettingKey.COACHING_ENABLED, String.valueOf(form.coachingEnabled()),
                SettingKey.SITE_NOTICE, notice));
    }

    public String saveBudget(BudgetForm form) {
        requireBetween(form.errorAlertPercent(), 1, 100, SettingKey.ERROR_ALERT_PERCENT);

        return save(Map.of(
                SettingKey.MONTHLY_BUDGET, money(form.monthlyBudget(), SettingKey.MONTHLY_BUDGET),
                SettingKey.INPUT_PRICE, money(form.inputPrice(), SettingKey.INPUT_PRICE),
                SettingKey.OUTPUT_PRICE, money(form.outputPrice(), SettingKey.OUTPUT_PRICE),
                SettingKey.VOICE_MINUTE_PRICE, money(form.voiceMinutePrice(), SettingKey.VOICE_MINUTE_PRICE),
                SettingKey.ERROR_ALERT_PERCENT, form.errorAlertPercent().toString()));
    }

    private synchronized String save(Map<SettingKey, String> values) {
        List<AppSetting> changed = new ArrayList<>();
        List<String> summary = new ArrayList<>();

        for (SettingKey key : SettingKey.values()) {
            String next = values.get(key);

            if (next != null && !next.equals(value(key))) {
                changed.add(new AppSetting(key, next, Instant.now()));
                summary.add(key.getLabel() + ": " + text(value(key)) + " thành " + text(next));
            }
        }

        repository.saveAll(changed);
        reload();
        return String.join("; ", summary);
    }

    private void reload() {
        Map<SettingKey, String> values = new EnumMap<>(SettingKey.class);
        repository.findAll().forEach(setting -> values.put(setting.getKey(), setting.getValue()));
        saved = values;
    }

    private String value(SettingKey key) {
        return saved.getOrDefault(key, defaults.get(key));
    }

    private int number(SettingKey key) {
        return Integer.parseInt(value(key));
    }

    private BigDecimal money(SettingKey key) {
        return new BigDecimal(value(key));
    }

    private static String text(String value) {
        return switch (value) {
            case "true" -> "bật";
            case "false" -> "tắt";
            case "" -> "trống";
            default -> value;
        };
    }

    private static String money(BigDecimal value, SettingKey key) {
        require(value != null && value.signum() >= 0 && value.compareTo(MAX_MONEY) <= 0 && value.scale() <= 6,
                key.getLabel() + " cần từ 0 tới 1.000.000, tối đa 6 chữ số lẻ");
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }

    private static void requireBetween(Integer value, int min, int max, SettingKey key) {
        require(value != null && value >= min && value <= max,
                key.getLabel() + " cần từ " + min + " tới " + max);
    }
}
