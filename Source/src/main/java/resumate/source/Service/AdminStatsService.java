package resumate.source.Service;

import org.springframework.stereotype.Service;
import resumate.source.DTO.AiStats;
import resumate.source.DTO.BarRow;
import resumate.source.DTO.BudgetForm;
import resumate.source.DTO.BudgetView;
import resumate.source.DTO.ColumnChart;
import resumate.source.DTO.FailedLogins;
import resumate.source.DTO.FeedbackShare;
import resumate.source.DTO.InterviewFilter;
import resumate.source.DTO.InterviewStats;
import resumate.source.DTO.Kpi;
import resumate.source.DTO.LineChart;
import resumate.source.DTO.OverviewStats;
import resumate.source.DTO.Period;
import resumate.source.Model.AiCall;
import resumate.source.Model.AiOutcome;
import resumate.source.Model.AiTask;
import resumate.source.Model.AuditLog;
import resumate.source.Model.Feedback;
import resumate.source.Model.FeedbackFeature;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewStat;
import resumate.source.Model.InterviewStyle;
import resumate.source.Repository.AiCallRepository;
import resumate.source.Repository.AuditLogRepository;
import resumate.source.Repository.FeedbackRepository;
import resumate.source.Repository.InterviewStatRepository;
import resumate.source.Repository.UserAccountRepository;
import resumate.source.Ultilities.IpNetwork;
import resumate.source.Ultilities.Numbers;
import resumate.source.Ultilities.VietnamTime;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Tính các con số và biểu đồ của trang quản trị. Chỉ có số đếm, không có nội dung của người dùng.
 * Gộp theo ngày bằng Java để kết quả giống nhau trên H2 và MySQL.
 */
@Service
public class AdminStatsService {

    private static final double TOKENS_PER_PRICE = 1_000_000;
    private static final int SIGN_UP_WEEKS = 12;
    private static final int MAX_NETWORKS = 10;
    private static final List<String> DAY_NAMES =
            List.of("Thứ hai", "Thứ ba", "Thứ tư", "Thứ năm", "Thứ sáu", "Thứ bảy", "Chủ nhật");

    private final AiCallRepository aiCalls;
    private final InterviewStatRepository interviews;
    private final FeedbackRepository feedback;
    private final AuditLogRepository auditLogs;
    private final UserAccountRepository users;
    private final SettingsService settings;

    public AdminStatsService(AiCallRepository aiCalls, InterviewStatRepository interviews,
                             FeedbackRepository feedback, AuditLogRepository auditLogs,
                             UserAccountRepository users, SettingsService settings) {
        this.aiCalls = aiCalls;
        this.interviews = interviews;
        this.feedback = feedback;
        this.auditLogs = auditLogs;
        this.users = users;
        this.settings = settings;
    }

    // ===================== Tổng quan =====================

    public OverviewStats overview(Period period) {
        List<InterviewStat> stats = interviews.findBetween(period.from(), period.now());
        List<InterviewStat> before = interviews.findBetween(period.previousFrom(), period.previousTo());

        List<Kpi> kpis = List.of(
                Kpi.count("Người dùng hoạt động", auditLogs.countUsers(period.from(), period.now()),
                        auditLogs.countUsers(period.previousFrom(), period.previousTo())),
                Kpi.count("Buổi tập đã tạo", stats.size(), before.size()),
                finishedKpi(stats, before),
                errorKpi(period),
                budget(period.now()).kpi());

        long[][] counts = {
                perSlot(period, times(stats, stat -> stat.getStyle() == InterviewStyle.SIMULATION)),
                perSlot(period, times(stats, stat -> stat.getStyle() == InterviewStyle.COACHING)),
                perSlot(period, aiCalls.times(AiTask.CV_EVALUATION, AiOutcome.SUCCESS, period.from(), period.now()))};

        return new OverviewStats(kpis, ColumnChart.of(List.of(InterviewStyle.SIMULATION.getLabel(),
                InterviewStyle.COACHING.getLabel(), AiTask.CV_EVALUATION.getLabel()), period.slots(), counts, ""),
                funnel(stats));
    }

    private Kpi errorKpi(Period period) {
        return Kpi.share("Lần gọi AI bị lỗi",
                aiCalls.countOtherThan(AiOutcome.SUCCESS, period.from(), period.now()),
                aiCalls.countBetween(period.from(), period.now()),
                aiCalls.countOtherThan(AiOutcome.SUCCESS, period.previousFrom(), period.previousTo()),
                aiCalls.countBetween(period.previousFrom(), period.previousTo()), "chưa có lần gọi nào");
    }

    /**
     * Chi phí từ đầu tháng (giờ Việt Nam), tính theo đơn giá đang đặt.
     */
    public BudgetView budget(Instant now) {
        BudgetForm prices = settings.budget();
        Instant month = LocalDate.ofInstant(now, VietnamTime.ZONE).withDayOfMonth(1)
                .atStartOfDay(VietnamTime.ZONE).toInstant();
        AiCallRepository.TokenSum tokens = aiCalls.paidTokens(AiCall.LOCAL_MODEL, month, now);
        double spent = tokenCost(prices, tokens.getInput(), tokens.getOutput())
                + voiceCost(prices, interviews.totalSeconds(InterviewMode.VOICE, month, now));
        double budget = prices.monthlyBudget().doubleValue();

        return new BudgetView(isPriced(prices), spent, budget,
                budget <= 0 ? null : (int) Math.floor(100 * spent / budget));
    }

    private static boolean isPriced(BudgetForm prices) {
        return prices.inputPrice().signum() + prices.outputPrice().signum() + prices.voiceMinutePrice().signum() > 0;
    }

    private static double tokenCost(BudgetForm prices, long input, long output) {
        return (input * prices.inputPrice().doubleValue() + output * prices.outputPrice().doubleValue()) / TOKENS_PER_PRICE;
    }

    private static double voiceCost(BudgetForm prices, long seconds) {
        return seconds / 60.0 * prices.voiceMinutePrice().doubleValue();
    }

    // ===================== AI và chi phí =====================

    public AiStats ai(Period period) {
        List<AiCall> calls = aiCalls.findBetween(period.from(), period.now());
        BudgetForm prices = settings.budget();
        // Mở phiên giọng nói xong ngay nên không nói lên thời gian chờ AI trả lời.
        List<AiCall> answered = calls.stream()
                .filter(call -> call.getOutcome() == AiOutcome.SUCCESS && call.getTask() != AiTask.VOICE_TOKEN)
                .toList();
        long tokens = calls.stream().mapToLong(AdminStatsService::tokens).sum();
        long voiceSeconds = interviews.totalSeconds(InterviewMode.VOICE, period.from(), period.now());
        double cost = voiceCost(prices, voiceSeconds) + calls.stream().mapToDouble(call -> cost(prices, call)).sum();
        Double median = percentile(answered, 50);

        List<Kpi> kpis = List.of(
                Kpi.count("Lần gọi AI", calls.size(), aiCalls.countBetween(period.previousFrom(), period.previousTo())),
                errorKpi(period),
                new Kpi("Thời gian chờ thường gặp", median == null ? "Chưa có" : Numbers.seconds(median),
                        "một nửa số lần nhanh hơn mức này"),
                new Kpi("Token đã dùng", Numbers.compact(tokens), "không tính giọng nói"),
                isPriced(prices)
                        ? new Kpi("Chi phí ước tính", Numbers.usd(cost), "trong khoảng đang xem")
                        : new Kpi("Phút giọng nói", Numbers.count(voiceSeconds / 60), "trong khoảng đang xem"));

        return new AiStats(kpis, errorChart(period, calls), waitingChart(period, answered), isPriced(prices),
                taskBars(calls, prices, voiceSeconds), failureBars(calls));
    }

    private LineChart errorChart(Period period, List<AiCall> calls) {
        long[] all = perSlot(period, calls.stream().map(AiCall::getCreatedAt).toList());
        long[] failed = perSlot(period, calls.stream().filter(call -> call.getOutcome() != AiOutcome.SUCCESS)
                .map(AiCall::getCreatedAt).toList());
        Double[] rates = new Double[all.length];
        List<String> notes = new ArrayList<>();

        for (int i = 0; i < all.length; i++) {
            rates[i] = all[i] == 0 ? null : Numbers.percent(failed[i], all[i]);
            notes.add(" (" + Numbers.count(failed[i]) + " trên " + Numbers.count(all[i]) + " lần gọi)");
        }

        return LineChart.of(List.of("Tỉ lệ lỗi"), period.slots(), new Double[][]{rates}, notes,
                "%", settings.errorAlertPercent(), "Ngưỡng cảnh báo");
    }

    private LineChart waitingChart(Period period, List<AiCall> answered) {
        Map<Integer, List<AiCall>> bySlot = answered.stream()
                .collect(Collectors.groupingBy(call -> period.slotOf(call.getCreatedAt())));
        Double[] typical = new Double[period.slotCount()];
        Double[] slow = new Double[period.slotCount()];
        List<String> notes = new ArrayList<>();

        for (int i = 0; i < period.slotCount(); i++) {
            List<AiCall> slot = bySlot.getOrDefault(i, List.of());
            typical[i] = percentile(slot, 50);
            slow[i] = percentile(slot, 95);
            notes.add(" (" + Numbers.count(slot.size()) + " lần gọi)");
        }

        return LineChart.of(List.of("Thường gặp", "Chậm"), period.slots(), new Double[][]{typical, slow}, notes,
                "giây", null, null);
    }

    /**
     * Số giây mà percent phần trăm số lần gọi không vượt quá; null nếu không có lần nào.
     */
    static Double percentile(List<AiCall> calls, int percent) {
        if (calls.isEmpty()) {
            return null;
        }

        int[] sorted = calls.stream().mapToInt(AiCall::getDurationMs).sorted().toArray();
        return sorted[(int) Math.ceil(percent / 100.0 * sorted.length) - 1] / 1000.0;
    }

    private static List<BarRow> taskBars(List<AiCall> calls, BudgetForm prices, long voiceSeconds) {
        boolean priced = isPriced(prices);
        Map<String, Double> amounts = calls.stream().filter(call -> call.getTask() != AiTask.VOICE_TOKEN)
                .collect(Collectors.groupingBy(call -> call.getTask().getLabel(),
                        Collectors.summingDouble(call -> priced ? cost(prices, call) : tokens(call))));

        if (priced && voiceSeconds > 0) {
            amounts.put("Giọng nói", voiceCost(prices, voiceSeconds));
        }

        return bars(amounts, amount -> priced ? Numbers.usd(amount) : Numbers.count(Math.round(amount)) + " token");
    }

    private static List<BarRow> failureBars(List<AiCall> calls) {
        Map<String, Double> amounts = calls.stream().filter(call -> call.getOutcome() != AiOutcome.SUCCESS)
                .collect(Collectors.groupingBy(call -> call.getOutcome().getLabel(), Collectors.summingDouble(call -> 1)));
        return bars(amounts, amount -> Numbers.count(Math.round(amount)) + " lần");
    }

    private static List<BarRow> bars(Map<String, Double> amounts, Function<Double, String> text) {
        double max = amounts.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
        return amounts.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .map(entry -> BarRow.of(entry.getKey(), entry.getValue(), max, text.apply(entry.getValue())))
                .toList();
    }

    private static double cost(BudgetForm prices, AiCall call) {
        return AiCall.LOCAL_MODEL.equals(call.getModel()) ? 0
                : tokenCost(prices, orZero(call.getInputTokens()), orZero(call.getOutputTokens()));
    }

    private static long tokens(AiCall call) {
        return orZero(call.getInputTokens()) + orZero(call.getOutputTokens());
    }

    private static long orZero(Integer value) {
        return value == null ? 0 : value;
    }

    // ===================== Buổi tập =====================

    public InterviewStats interviews(Period period, InterviewFilter filter) {
        List<InterviewStat> stats = interviews.findBetween(period.from(), period.now()).stream()
                .filter(filter::matches).toList();
        List<InterviewStat> before = interviews.findBetween(period.previousFrom(), period.previousTo()).stream()
                .filter(filter::matches).toList();
        List<InterviewStat> answered = stats.stream().filter(InterviewStat::isAnswered).toList();
        double answers = answered.stream().mapToInt(InterviewStat::getAnswerCount).average().orElse(0);
        double seconds = answered.stream().mapToInt(InterviewStat::getDurationSeconds).average().orElse(0);

        List<Kpi> kpis = List.of(
                Kpi.count("Buổi tập đã tạo", stats.size(), before.size()),
                finishedKpi(stats, before),
                new Kpi("Lượt trả lời mỗi buổi", answered.isEmpty() ? "Chưa có" : Numbers.decimal(answers, 1), "trung bình"),
                new Kpi("Thời lượng mỗi buổi", answered.isEmpty() ? "Chưa có" : Numbers.decimal(seconds / 60, 1) + " phút", "trung bình"),
                new Kpi("Trả lời bằng giọng nói", stats.isEmpty() ? "Chưa có" : Numbers.share(
                        stats.stream().filter(stat -> stat.getMode() == InterviewMode.VOICE).count(), stats.size()), "số buổi"));

        return new InterviewStats(kpis, funnel(stats), stops(stats), hours(stats), stats.isEmpty());
    }

    private static Kpi finishedKpi(List<InterviewStat> stats, List<InterviewStat> before) {
        return Kpi.share("Đi hết câu hỏi", count(stats, InterviewStat::isFinished), stats.size(),
                count(before, InterviewStat::isFinished), before.size(), "chưa có buổi tập nào");
    }

    /**
     * Mỗi bước chỉ đếm những buổi đã qua bước trước.
     */
    private static List<BarRow> funnel(List<InterviewStat> stats) {
        if (stats.isEmpty()) {
            return List.of();
        }

        return List.of(
                step("Tạo buổi tập", stats.size(), stats),
                step("Vào phòng", count(stats, stat -> stat.getEnteredAt() != null), stats),
                step("Có trả lời", count(stats, InterviewStat::isAnswered), stats),
                step("Tới câu cuối", count(stats, InterviewStat::isFinished), stats),
                step("Nhận kết quả", count(stats, stat -> stat.isFinished() && stat.getResultAt() != null), stats));
    }

    private static BarRow step(String label, long count, List<InterviewStat> all) {
        String share = all.size() < Numbers.MIN_FOR_PERCENT ? "" : ", " + Numbers.share(count, all.size());
        return BarRow.of(label, count, all.size(), Numbers.count(count) + share);
    }

    /**
     * Những buổi đã vào phòng nhưng dừng trước câu cuối, theo câu xa nhất đã tới.
     */
    private static ColumnChart stops(List<InterviewStat> stats) {
        List<InterviewStat> stopped = stats.stream()
                .filter(stat -> stat.getEndedAt() != null && !stat.isFinished()).toList();
        int last = stopped.stream().filter(InterviewStat::isAnswered)
                .mapToInt(InterviewStat::getReachedQuestion).max().orElse(0);
        long[] counts = new long[last + 1];
        List<Period.Slot> slots = new ArrayList<>();

        for (int i = 0; i <= last; i++) {
            slots.add(i == 0 ? new Period.Slot("Chưa trả lời", "Chưa trả lời câu nào")
                    : new Period.Slot("Câu " + i, "Dừng ở câu " + i));
        }

        stopped.forEach(stat -> counts[stat.isAnswered() ? stat.getReachedQuestion() : 0]++);
        return ColumnChart.of(List.of("Buổi dừng giữa chừng"), slots, new long[][]{counts}, "buổi");
    }

    private static List<InterviewStats.HeatRow> hours(List<InterviewStat> stats) {
        long[][] counts = new long[DayOfWeek.values().length][24];

        for (InterviewStat stat : stats) {
            ZonedDateTime time = stat.getCreatedAt().atZone(VietnamTime.ZONE);
            counts[time.getDayOfWeek().ordinal()][time.getHour()]++;
        }

        long max = Arrays.stream(counts).flatMapToLong(Arrays::stream).max().orElse(0);
        List<InterviewStats.HeatRow> rows = new ArrayList<>();

        for (int day = 0; day < counts.length; day++) {
            List<InterviewStats.HeatCell> cells = new ArrayList<>();

            for (int hour = 0; hour < 24; hour++) {
                long count = counts[day][hour];
                cells.add(new InterviewStats.HeatCell(count == 0 ? 0 : (int) Math.ceil(4.0 * count / max),
                        DAY_NAMES.get(day) + ", " + hour + " giờ: " + Numbers.count(count) + " buổi", count));
            }

            rows.add(new InterviewStats.HeatRow(DAY_NAMES.get(day), cells));
        }

        return rows;
    }

    // ===================== Phản hồi =====================

    public List<FeedbackShare> feedback(Period period) {
        Map<FeedbackFeature, List<Feedback>> byFeature = feedback.findBetween(period.from(), period.now()).stream()
                .collect(Collectors.groupingBy(Feedback::getFeature, () -> new EnumMap<>(FeedbackFeature.class),
                        Collectors.toList()));

        return Arrays.stream(FeedbackFeature.values()).map(feature -> {
            List<Feedback> items = byFeature.getOrDefault(feature, List.of());
            long helpful = count(items, Feedback::isHelpful);
            double width = Numbers.percent(helpful, items.size());
            return new FeedbackShare(feature.getLabel(), Numbers.css(width), Numbers.css(100 - width),
                    Numbers.share(helpful, items.size()), Numbers.share(items.size() - helpful, items.size()), items.isEmpty());
        }).toList();
    }

    // ===================== Người dùng và đăng nhập =====================

    /**
     * Tài khoản mới theo tuần, không tính tài khoản đã bị xóa.
     */
    public ColumnChart signUps() {
        Instant now = Instant.now();
        Instant from = LocalDate.ofInstant(now, VietnamTime.ZONE).minusDays(SIGN_UP_WEEKS * 7L - 1)
                .atStartOfDay(VietnamTime.ZONE).toInstant();
        long[] counts = new long[SIGN_UP_WEEKS];
        List<Period.Slot> slots = new ArrayList<>();

        for (int i = 0; i < SIGN_UP_WEEKS; i++) {
            Instant start = from.plus(Duration.ofDays(i * 7L));
            String label = VietnamTime.format(start, "dd/MM");
            slots.add(new Period.Slot(label, label + " tới " + VietnamTime.format(start.plus(Duration.ofDays(6)), "dd/MM")));
        }

        for (Instant time : users.createdSince(from)) {
            counts[Math.min(SIGN_UP_WEEKS - 1, (int) (Duration.between(from, time).toDays() / 7))]++;
        }

        return ColumnChart.of(List.of("Tài khoản mới"), slots, new long[][]{counts}, "tài khoản");
    }

    public FailedLogins failedLogins() {
        Instant from = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(Duration.ofHours(23));
        List<AuditLog> failures = auditLogs.failedLoginsSince(from);
        long[] counts = new long[24];
        List<Period.Slot> slots = new ArrayList<>();

        for (int i = 0; i < counts.length; i++) {
            Instant start = from.plus(Duration.ofHours(i));
            slots.add(new Period.Slot(VietnamTime.format(start, "H'h'"), VietnamTime.format(start, "H 'giờ ngày' dd/MM")));
        }

        failures.forEach(entry -> counts[Math.min(23, (int) Duration.between(from, entry.getCreatedAt()).toHours())]++);

        return new FailedLogins(ColumnChart.of(List.of("Đăng nhập thất bại"), slots, new long[][]{counts}, "lần"),
                byNetwork(failures).values().stream()
                        .sorted(Comparator.comparingInt((List<AuditLog> list) -> list.size()).reversed())
                        .limit(MAX_NETWORKS)
                        .map(AdminStatsService::network)
                        .toList());
    }

    /**
     * Số lần đăng nhập thất bại nhiều nhất từ một mạng.
     */
    public int mostFailedLoginsSince(Instant from) {
        return byNetwork(auditLogs.failedLoginsSince(from)).values().stream().mapToInt(List::size).max().orElse(0);
    }

    private static Map<String, List<AuditLog>> byNetwork(List<AuditLog> failures) {
        return failures.stream().filter(entry -> entry.getIpAddress() != null)
                .collect(Collectors.groupingBy(entry -> IpNetwork.of(entry.getIpAddress())));
    }

    private static FailedLogins.Network network(List<AuditLog> failures) {
        AuditLog last = failures.stream().max(Comparator.comparing(AuditLog::getCreatedAt)).orElseThrow();
        return new FailedLogins.Network(last.getIpAddress(), failures.size(),
                failures.stream().map(AuditLog::getUserEmail).filter(Objects::nonNull).distinct().count(),
                VietnamTime.format(last.getCreatedAt()));
    }

    // ===================== Hỗ trợ =====================

    private static List<Instant> times(List<InterviewStat> stats, Predicate<InterviewStat> filter) {
        return stats.stream().filter(filter).map(InterviewStat::getCreatedAt).toList();
    }

    private static long[] perSlot(Period period, List<Instant> times) {
        long[] counts = new long[period.slotCount()];
        times.forEach(time -> counts[period.slotOf(time)]++);
        return counts;
    }

    private static <T> long count(List<T> items, Predicate<T> filter) {
        return items.stream().filter(filter).count();
    }
}
