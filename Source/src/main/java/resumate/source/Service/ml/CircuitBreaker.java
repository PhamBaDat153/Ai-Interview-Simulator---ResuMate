package resumate.source.Service.ml;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Ngắt mạch: sau vài lỗi liên tiếp thì từ chối ngay trong một khoảng thời gian, để trang web không phải
 * chờ một dịch vụ đang hỏng. Hết khoảng đó cho một yêu cầu đi thử; thành công thì mở lại bình thường.
 */
public class CircuitBreaker {

    private final int threshold;
    private final Duration openFor;
    private final Clock clock;

    private int failures;
    private Instant retryAt = Instant.MIN;

    public CircuitBreaker(int threshold, Duration openFor, Clock clock) {
        this.threshold = threshold;
        this.openFor = openFor;
        this.clock = clock;
    }

    public synchronized boolean tryAcquire() {
        if (failures < threshold) {
            return true;
        }

        if (clock.instant().isBefore(retryAt)) {
            return false;
        }

        // Trong lúc yêu cầu thử chưa có kết quả, các yêu cầu khác vẫn bị từ chối.
        retryAt = clock.instant().plus(openFor);
        return true;
    }

    public synchronized void succeeded() {
        failures = 0;
    }

    /**
     * @return số lần hỏng liên tiếp tính tới lần này
     */
    public synchronized int failed() {
        retryAt = clock.instant().plus(openFor);
        return ++failures;
    }
}
