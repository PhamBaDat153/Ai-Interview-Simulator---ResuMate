package resumate.source.DTO;

import java.util.List;

/**
 * Đăng nhập thất bại trong 24 giờ qua.
 */
public record FailedLogins(ColumnChart chart, List<Network> networks) {

    public record Network(String address, long times, long accounts, String lastText) {
    }
}
