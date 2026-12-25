package resumate.source.Ultilities;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class SlidingWindowTest {

    private Instant now = Instant.parse("2027-01-01T00:00:00Z");
    private final SlidingWindow window = new SlidingWindow(Duration.ofHours(1), new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    });

    @Test
    void placesBecomeFreeOneByOne() {
        assertThat(window.tryAdd("an", 2)).isTrue();
        now = now.plus(Duration.ofMinutes(20));
        assertThat(window.tryAdd("an", 2)).isTrue();
        assertThat(window.tryAdd("an", 2)).isFalse();
        assertThat(window.tryAdd("binh", 2)).isTrue();
        assertThat(window.untilNext("an")).isEqualTo(Duration.ofMinutes(40));

        now = now.plus(Duration.ofMinutes(40));
        assertThat(window.tryAdd("an", 2)).isTrue();
        assertThat(window.tryAdd("an", 2)).isFalse();
    }

    @Test
    void oneIpv6NetworkIsOneGuest() {
        assertThat(IpNetwork.of("2001:db8:1:2::1")).isEqualTo(IpNetwork.of("2001:db8:1:2:ffff:1:2:3"));
        assertThat(IpNetwork.of("2001:db8:1:2::1")).isNotEqualTo(IpNetwork.of("2001:db8:1:3::1"));
        assertThat(IpNetwork.of("10.0.0.1")).isEqualTo("10.0.0.1");
        assertThat(IpNetwork.of("unknown")).isEqualTo("unknown");
    }
}
