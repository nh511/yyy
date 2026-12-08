package local.yyy.accounts;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

final class LoginLimit {
    private static final long WINDOW = Duration.ofMinutes(15).toMillis();
    private final Clock clock;
    private final ConcurrentHashMap<Key, Window> windows = new ConcurrentHashMap<>();

    LoginLimit(Clock clock) { this.clock = clock; }

    record Key(String name, String source) {}
    record Window(long deadline, int count) {}

    Window reserve(Key key) {
        long now = clock.millis();
        windows.entrySet().removeIf(entry -> entry.getValue().deadline() <= now);
        var accepted = new AtomicReference<Window>();
        windows.compute(key, (ignored, current) -> {
            if (current == null || current.deadline <= now) current = new Window(now + WINDOW, 0);
            if (current.count >= 5) return current;
            var next = new Window(current.deadline, current.count + 1);
            accepted.set(next);
            return next;
        });
        return accepted.get();
    }

    void clear(Key key) { windows.remove(key); }
}
