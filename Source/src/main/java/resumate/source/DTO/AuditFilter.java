package resumate.source.DTO;

import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;
import resumate.source.Model.AuditAction;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Locale;

/**
 * Bộ lọc nhật ký: ngày, rồi giờ trong ngày, rồi phút trong giờ (theo giờ Việt Nam).
 */
public record AuditFilter(String user, AuditAction action, LocalDate day, Integer hour, Integer minute) {

    public AuditFilter {
        user = user == null ? "" : user.trim().toLowerCase(Locale.ROOT);
        hour = day == null || hour == null || hour < 0 || hour > 23 ? null : hour;
        minute = hour == null || minute == null || minute < 0 || minute > 59 ? null : minute;
    }

    public AuditFilter at(LocalDate newDay, Integer newHour, Integer newMinute) {
        return new AuditFilter(user, action, newDay, newHour, newMinute);
    }

    public String url() {
        return url(0);
    }

    public String url(int page) {
        UriComponentsBuilder url = UriComponentsBuilder.fromPath("/admin/audit");
        add(url, "user", user.isEmpty() ? null : user);
        add(url, "action", action);
        add(url, "day", day);
        add(url, "hour", hour);
        add(url, "minute", minute);
        add(url, "page", page == 0 ? null : page);
        return url.build(true).toUriString();
    }

    private static void add(UriComponentsBuilder url, String name, Object value) {
        if (value != null) {
            url.queryParam(name, UriUtils.encode(value.toString(), StandardCharsets.UTF_8));
        }
    }
}
