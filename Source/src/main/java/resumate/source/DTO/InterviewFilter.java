package resumate.source.DTO;

import resumate.source.Model.InterviewLevel;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewStat;
import resumate.source.Model.InterviewStyle;

/**
 * Bộ lọc của trang "Buổi tập"; null là tất cả.
 */
public record InterviewFilter(InterviewStyle style, InterviewMode mode, InterviewLevel level) {

    public boolean matches(InterviewStat stat) {
        return (style == null || stat.getStyle() == style)
                && (mode == null || stat.getMode() == mode)
                && (level == null || stat.getLevel() == level);
    }
}
