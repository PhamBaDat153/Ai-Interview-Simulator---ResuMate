package resumate.source.DTO;

import resumate.source.Model.InterviewLevel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Lời giải thích mức khớp giữa CV và tin tuyển dụng, dùng chung cho ứng viên và nhà tuyển dụng.
 */
public record MatchView(List<Requirement> requirements, List<Suggestion> suggestions, Level level) {

    // Từ mức này trở lên coi là CV có bằng chứng cho yêu cầu.
    static final double COVERED = 0.6;

    /**
     * quote: đoạn trong CV cho thấy kỹ năng; null khi không có đoạn nào đủ gần.
     * notes: những gì còn thiếu hoặc cần xem thêm.
     */
    public record Requirement(String text, boolean must, int percent, boolean covered, String quote, List<String> notes) {
    }

    /**
     * Nếu ứng viên có thêm skill thì điểm ước tính đổi từ before sang after (0-100).
     */
    public record Suggestion(String skill, int before, int after) {
    }

    /**
     * Có khi cấp bậc của tin lệch xa kinh nghiệm trong CV và làm điểm giảm penalty phần trăm.
     */
    public record Level(String jobLevel, int years, int penalty) {
    }

    public static MatchView of(ExplanationView explanation) {
        if (explanation == null) {
            return new MatchView(List.of(), List.of(), null);
        }

        List<Requirement> requirements = orEmpty(explanation.getCoverage()).stream()
                .filter(item -> item.getRequirement() != null && item.getRequirement().getText() != null)
                .map(MatchView::requirement)
                // Yêu cầu bắt buộc lên trước, trong mỗi nhóm thì phần còn thiếu lên trước.
                .sorted(Comparator.comparing((Requirement item) -> !item.must())
                        .thenComparing(Requirement::covered)
                        .thenComparing(Requirement::percent))
                .toList();

        List<Suggestion> suggestions = orEmpty(explanation.getCounterfactuals()).stream()
                .filter(item -> item.getAdd() != null && !item.getAdd().isEmpty()
                        && item.getScoreBefore() != null && item.getScoreAfter() != null)
                .map(item -> new Suggestion(String.join(", ", item.getAdd()),
                        percent(item.getScoreBefore()), percent(item.getScoreAfter())))
                .filter(item -> item.after() > item.before())
                .toList();

        return new MatchView(requirements, suggestions, level(explanation.getLevel()));
    }

    public long coveredCount() {
        return requirements.stream().filter(Requirement::covered).count();
    }

    public static int percent(Double value) {
        return value == null ? 0 : (int) Math.round(Math.clamp(value, 0.0, 1.0) * 100);
    }

    private static Level level(ExplanationView.LevelFit fit) {
        if (fit == null || fit.job() == null || fit.years() == null || fit.factor() == null || fit.factor() >= 1) {
            return null;
        }

        return new Level(InterviewLevel.valueOf(fit.job()).getLabel(), (int) Math.round(fit.years()), 100 - percent(fit.factor()));
    }

    private static Requirement requirement(RequirementCoverage item) {
        RequirementCoverage.Years years = item.getYears();
        double coverage = Objects.requireNonNullElse(item.getCoverage(), 0.0);
        // Trích dẫn chỉ nói về kỹ năng, nên thiếu số năm thì vẫn trích và ghi chú thêm.
        boolean skill = coverage / (years == null ? 1 : years.factor()) >= COVERED;
        List<String> notes = new ArrayList<>();
        String missing = String.join(", ", orEmpty(item.getMissing()));

        if (!skill || !missing.isEmpty()) {
            notes.add(missing.isEmpty() ? "Chưa thấy trong CV" : "Chưa thấy trong CV: " + missing);
        }

        if (skill && years != null) {
            notes.add(years.shown() == null ? "Chưa đọc được số năm kinh nghiệm trong CV"
                    : Math.round(years.shown()) == 0 ? "CV chưa cho thấy kinh nghiệm làm việc"
                    : "CV cho thấy tổng cộng khoảng " + Math.round(years.shown()) + " năm kinh nghiệm");
        }

        return new Requirement(item.getRequirement().getText(), !"NICE".equals(item.getKind()), percent(coverage),
                skill && (years == null || years.enough()), skill ? quote(item) : null, notes);
    }

    // Cả câu nói được nhiều hơn một chữ trong danh sách kỹ năng.
    private static String quote(RequirementCoverage item) {
        return Stream.of(Optional.ofNullable(item.getSentence()), Optional.ofNullable(item.getBestCvSpan()))
                .flatMap(Optional::stream)
                .map(TextSpanView::getText)
                .filter(text -> text != null && !text.isBlank())
                .findFirst().orElse(null);
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}
