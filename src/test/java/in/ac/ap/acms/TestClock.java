package in.ac.ap.acms;

import org.springframework.context.annotation.Primary;

import java.time.*;

/** The real time, until a test moves it forward to check due dates. */
@Primary
class TestClock extends Clock {
    volatile Duration ahead = Duration.ZERO;

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return Clock.fixed(instant(), zone);
    }

    @Override
    public Instant instant() {
        return Instant.now().plus(ahead);
    }
}
