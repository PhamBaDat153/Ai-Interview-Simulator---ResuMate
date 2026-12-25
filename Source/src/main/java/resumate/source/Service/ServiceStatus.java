package resumate.source.Service;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lần gọi gần nhất tới các dịch vụ bên ngoài có thành công không, tính từ lúc trang web khởi động.
 */
@Component
public class ServiceStatus {

    public enum Service {
        MAIL, STORAGE
    }

    public record Result(boolean success, Instant time) {
    }

    private final Map<Service, Result> results = new ConcurrentHashMap<>();

    public void report(Service service, boolean success) {
        results.put(service, new Result(success, Instant.now()));
    }

    public Optional<Result> last(Service service) {
        return Optional.ofNullable(results.get(service));
    }
}
