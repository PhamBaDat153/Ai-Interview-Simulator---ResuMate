package resumate.source.Ultilities;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Đếm số lần xảy ra của từng khóa trong một khoảng thời gian vừa qua. Chỉ giữ trong bộ nhớ.
 */
public final class SlidingWindow {

    private static final int MAX_KEYS = 10_000;

    private final Duration length;
    private final Clock clock;
    // Bỏ khóa lâu không dùng nhất khi đầy, để không ai làm tràn bộ nhớ bằng cách tạo nhiều khóa.
    private final Map<String, Deque<Instant>> times = new LinkedHashMap<>(16, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Deque<Instant>> eldest) {
            return size() > MAX_KEYS;
        }
    };

    public SlidingWindow(Duration length, Clock clock) {
        this.length = length;
        this.clock = clock;
    }

    public synchronized int count(String key) {
        return recent(key).size();
    }

    public synchronized void add(String key) {
        Deque<Instant> recent = recent(key);
        recent.addLast(clock.instant());
        times.put(key, recent);
    }

    /**
     * Ghi thêm một lần nếu chưa tới giới hạn; trả về false nếu đã tới.
     */
    public synchronized boolean tryAdd(String key, int limit) {
        if (count(key) >= limit) {
            return false;
        }

        add(key);
        return true;
    }

    public synchronized void clear(String key) {
        times.remove(key);
    }

    /**
     * Còn bao lâu thì lần cũ nhất hết được tính.
     */
    public synchronized Duration untilNext(String key) {
        Instant oldest = recent(key).peekFirst();
        return oldest == null ? Duration.ZERO : Duration.between(clock.instant(), oldest.plus(length));
    }

    private Deque<Instant> recent(String key) {
        Deque<Instant> recent = times.getOrDefault(key, new ArrayDeque<>());
        Instant start = clock.instant().minus(length);

        while (!recent.isEmpty() && !recent.peekFirst().isAfter(start)) {
            recent.removeFirst();
        }

        return recent;
    }
}
