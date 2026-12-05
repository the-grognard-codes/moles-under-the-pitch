package com.fumbbl.ffb.server.match;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicLong;

/** Process-local epoch milliseconds shared by retention decisions and admission. */
final class MatchClock extends Clock {
    private final Clock source;
    private final AtomicLong latest;

    MatchClock(Clock source) {
        this(source, new AtomicLong(Long.MIN_VALUE));
    }

    private MatchClock(Clock source, AtomicLong latest) {
        this.source = source;
        this.latest = latest;
    }

    long observe(long sample) { return latest.accumulateAndGet(sample, Math::max); }
    @Override public long millis() { return observe(source.millis()); }
    @Override public Instant instant() { return Instant.ofEpochMilli(millis()); }
    @Override public ZoneId getZone() { return source.getZone(); }
    @Override public Clock withZone(ZoneId zone) { return new MatchClock(source.withZone(zone), latest); }
}
