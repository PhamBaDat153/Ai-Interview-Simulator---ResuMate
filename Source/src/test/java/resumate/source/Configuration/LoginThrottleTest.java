package resumate.source.Configuration;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class LoginThrottleTest {

    private static class MovingClock extends Clock {
        private Instant now = Instant.parse("2027-01-01T00:00:00Z");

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
    }

    private final MovingClock clock = new MovingClock();
    private final LoginThrottle throttle = new LoginThrottle(clock);

    private void fail(int times) {
        for (int index = 0; index < times; index++) {
            throttle.failed("an@example.com", "10.0.0.1");
        }
    }

    @Test
    void blocksTheFifthFailureForThatEmailAndAddressOnly() {
        fail(LoginThrottle.MAX_FAILURES - 1);
        assertThat(throttle.isBlocked("an@example.com", "10.0.0.1")).isFalse();

        fail(1);
        assertThat(throttle.isBlocked(" AN@example.com ", "10.0.0.1")).isTrue();
        assertThat(throttle.isBlocked("an@example.com", "10.0.0.2")).isFalse();
        assertThat(throttle.isBlocked("binh@example.com", "10.0.0.1")).isFalse();
    }

    @Test
    void unblocksWhenTheWindowPassesOrAfterASuccessfulLogin() {
        fail(LoginThrottle.MAX_FAILURES);
        clock.now = clock.now.plus(LoginThrottle.WINDOW).minus(Duration.ofSeconds(1));
        assertThat(throttle.isBlocked("an@example.com", "10.0.0.1")).isTrue();
        clock.now = clock.now.plusSeconds(1);
        assertThat(throttle.isBlocked("an@example.com", "10.0.0.1")).isFalse();

        fail(LoginThrottle.MAX_FAILURES);
        throttle.succeeded("an@example.com", "10.0.0.1");
        assertThat(throttle.isBlocked("an@example.com", "10.0.0.1")).isFalse();
    }
}
