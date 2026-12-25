package resumate.source.Service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import resumate.source.DTO.AdminAlert;
import resumate.source.DTO.BudgetView;
import resumate.source.DTO.HealthItem;
import resumate.source.DTO.HealthItem.State;
import resumate.source.Model.AiOutcome;
import resumate.source.Repository.AiCallRepository;
import resumate.source.Service.ml.MlClient;
import resumate.source.Ultilities.Numbers;
import resumate.source.Ultilities.VietnamTime;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Trạng thái các dịch vụ và những việc quản trị viên cần xem ngay.
 */
@Service
public class SystemHealthService {

    private static final Duration RECENT = Duration.ofHours(1);
    // Ít hơn số này trong một giờ thì một lỗi lẻ cũng vượt ngưỡng.
    static final int MIN_CALLS = 20;
    static final int MAX_FAILED_LOGINS = 20;
    static final int BUDGET_WARNING = 80;

    private final JdbcTemplate jdbc;
    private final GeminiClient gemini;
    private final MlClient ml;
    private final AccountMailService mail;
    private final CloudinaryStorage storage;
    private final ServiceStatus status;
    private final AiCallRepository aiCalls;
    private final AdminStatsService stats;
    private final FeedbackService feedback;
    private final SettingsService settings;
    private final boolean localModel;

    public SystemHealthService(JdbcTemplate jdbc, GeminiClient gemini, MlClient ml, AccountMailService mail,
                               CloudinaryStorage storage, ServiceStatus status, AiCallRepository aiCalls,
                               AdminStatsService stats, FeedbackService feedback, SettingsService settings,
                               @Value("${llm.provider:gemini}") String provider) {
        this.jdbc = jdbc;
        this.gemini = gemini;
        this.ml = ml;
        this.mail = mail;
        this.storage = storage;
        this.status = status;
        this.aiCalls = aiCalls;
        this.stats = stats;
        this.feedback = feedback;
        this.settings = settings;
        this.localModel = "local".equalsIgnoreCase(provider.trim());
    }

    // ===================== Cần xử lý =====================

    public List<AdminAlert> alerts() {
        List<AdminAlert> alerts = new ArrayList<>();
        Instant now = Instant.now();
        Instant recent = now.minus(RECENT);

        if (!gemini.isConfigured()) {
            alerts.add(new AdminAlert(true, localModel
                    ? "Chưa có khóa Gemini nên phỏng vấn bằng giọng nói không chạy được."
                    : "Chưa có khóa Gemini nên mọi chức năng AI không chạy được.", "/admin/system", "Xem hệ thống"));
        }

        if (localModel && !ml.isRunning()) {
            alerts.add(new AdminAlert(true, "Không kết nối được dịch vụ ML đang chạy mô hình AI.", "/admin/system", "Xem hệ thống"));
        }

        long calls = aiCalls.countBetween(recent, now);
        long failed = aiCalls.countOtherThan(AiOutcome.SUCCESS, recent, now);

        if (calls >= MIN_CALLS && Numbers.percent(failed, calls) >= settings.errorAlertPercent()) {
            alerts.add(new AdminAlert(true, "AI lỗi " + Numbers.share(failed, calls) + " số lần gọi trong một giờ qua.",
                    "/admin/ai", "Xem lỗi"));
        }

        BudgetView budget = stats.budget(now);

        if (budget.percent() != null && budget.percent() >= BUDGET_WARNING) {
            alerts.add(new AdminAlert(budget.percent() >= 100, "Chi phí AI ước tính đã tới " + budget.percent()
                    + "% ngân sách tháng này.", "/admin/ai", "Xem chi phí"));
        }

        int logins = stats.mostFailedLoginsSince(recent);

        if (logins > MAX_FAILED_LOGINS) {
            alerts.add(new AdminAlert(true, Numbers.count(logins) + " lần đăng nhập thất bại từ một mạng trong một giờ qua.",
                    "/admin/system#dang-nhap", "Xem địa chỉ"));
        }

        if (lastFailed(ServiceStatus.Service.MAIL)) {
            alerts.add(new AdminAlert(true, "Email gần nhất không gửi được.", "/admin/system", "Xem hệ thống"));
        }

        if (lastFailed(ServiceStatus.Service.STORAGE)) {
            alerts.add(new AdminAlert(true, "Lần lưu hoặc tải file gần nhất bị lỗi.", "/admin/system", "Xem hệ thống"));
        }

        long waiting = feedback.waiting();

        if (waiting > 0) {
            alerts.add(new AdminAlert(false, Numbers.count(waiting) + " phản hồi chưa xử lý.", "/admin/feedback", "Đọc phản hồi"));
        }

        return alerts;
    }

    private boolean lastFailed(ServiceStatus.Service service) {
        return status.last(service).filter(result -> !result.success()).isPresent();
    }

    // ===================== Trạng thái =====================

    public List<HealthItem> services() {
        return List.of(database(), geminiItem(), mlItem(),
                external("Gửi email", mail.isEnabled(), ServiceStatus.Service.MAIL,
                        "Chưa cấu hình MAIL_HOST. Liên kết xác nhận chỉ được ghi trong log."),
                external("Lưu ảnh và CV (Cloudinary)", storage.isEnabled(), ServiceStatus.Service.STORAGE,
                        "Chưa cấu hình CLOUDINARY_URL. Người dùng không lưu được ảnh và CV mặc định."));
    }

    private HealthItem database() {
        String name = jdbc.execute((ConnectionCallback<String>) connection ->
                connection.getMetaData().getDatabaseProductName() + " " + connection.getMetaData().getDatabaseProductVersion());
        return new HealthItem("Cơ sở dữ liệu", State.OK, name);
    }

    private HealthItem geminiItem() {
        if (!gemini.isConfigured()) {
            return new HealthItem("Gemini", localModel ? State.OFF : State.BAD, "Chưa cấu hình GEMINI_API_KEY.");
        }

        Instant now = Instant.now();
        long calls = aiCalls.countBetween(now.minus(RECENT), now);
        long failed = aiCalls.countOtherThan(AiOutcome.SUCCESS, now.minus(RECENT), now);
        State state = calls == 0 || localModel ? State.UNKNOWN : failed == calls ? State.BAD : State.OK;
        return new HealthItem("Gemini", state, localModel ? "Chỉ dùng cho phỏng vấn bằng giọng nói."
                : calls == 0 ? "Chưa có lần gọi nào trong một giờ qua."
                : Numbers.count(calls) + " lần gọi trong một giờ qua, " + Numbers.count(failed) + " lần lỗi.");
    }

    private HealthItem mlItem() {
        if (ml.isRunning()) {
            return new HealthItem("Dịch vụ ML", State.OK, localModel
                    ? "Đang chạy mô hình AI của nhóm." : "Đang đối chiếu CV với mô tả công việc.");
        }

        return new HealthItem("Dịch vụ ML", localModel ? State.BAD : State.OFF, localModel
                ? "Không kết nối được. Mọi chức năng AI đang dùng mô hình này."
                : "Không chạy. Phỏng vấn vẫn dùng được, chỉ thiếu phần tìm yêu cầu còn thiếu trong CV.");
    }

    private HealthItem external(String name, boolean enabled, ServiceStatus.Service service, String offText) {
        if (!enabled) {
            return new HealthItem(name, State.OFF, offText);
        }

        return status.last(service)
                .map(result -> new HealthItem(name, result.success() ? State.OK : State.BAD,
                        (result.success() ? "Lần gần nhất thành công lúc " : "Lần gần nhất bị lỗi lúc ")
                                + VietnamTime.format(result.time()) + "."))
                .orElseGet(() -> new HealthItem(name, State.UNKNOWN, "Chưa dùng lần nào từ lúc trang web khởi động."));
    }
}
