package io.github.claniel.optimizer.edit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Changes waiting for /advisor confirm, one per person (or the console).
 * They expire after {@link #TTL}; an expired one cannot be confirmed.
 */
public final class PendingStore {
    public static final Duration TTL = Duration.ofSeconds(60);

    /** What confirm would do. */
    public enum Kind { APPLY, ROLLBACK }

    /** A waiting change. Exactly one of {@code plan} and {@code rollback} is set. */
    public record Action(Kind kind, Instant created, ChangePlanner.Plan plan, BackupStore.Manifest rollback,
                         List<String> summary) {
    }

    /** The result of taking a waiting change. */
    public record Taken(Action action, boolean expired) {
        public boolean present() {
            return action != null && !expired;
        }
    }

    private final Map<String, Action> waiting = new ConcurrentHashMap<>();
    private final Clock clock;

    public PendingStore(Clock clock) {
        this.clock = clock;
    }

    public Action put(String who, Kind kind, ChangePlanner.Plan plan, BackupStore.Manifest rollback,
                      List<String> summary) {
        Action a = new Action(kind, Instant.now(clock), plan, rollback, List.copyOf(summary));
        waiting.put(who, a);
        return a;
    }

    /** Removes and returns the waiting change of {@code who}. */
    public Taken take(String who) {
        Action a = waiting.remove(who);
        if (a == null) {
            return new Taken(null, false);
        }
        boolean expired = Duration.between(a.created(), Instant.now(clock)).compareTo(TTL) > 0;
        return new Taken(a, expired);
    }

    public boolean cancel(String who) {
        return waiting.remove(who) != null;
    }

    public long secondsLeft(Action a) {
        return Math.max(0, TTL.minus(Duration.between(a.created(), Instant.now(clock))).toSeconds());
    }
}
