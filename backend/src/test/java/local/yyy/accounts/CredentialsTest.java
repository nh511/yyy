package local.yyy.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import java.time.Clock;
import org.junit.jupiter.api.Test;

class CredentialsTest {
    @Test void canonicalUsernameAndBounds() {
        assertThat(Credentials.username("  AbC_10  ")).isEqualTo("abc_10");
        assertThat(Credentials.username("ab")).isNull();
        assertThat(Credentials.username("a".repeat(32))).hasSize(32);
        assertThat(Credentials.username("a".repeat(33))).isNull();
        assertThat(Credentials.username("a b")).isNull();
    }

    @Test void passwordBoundsAndEntireLongInputMatter() {
        var credentials = new Credentials();
        assertThat(Credentials.validPassword("a".repeat(11))).isFalse();
        assertThat(Credentials.validPassword("a".repeat(12))).isTrue();
        String prefix = new String(Character.toChars(0x1F680)).repeat(127);
        String input = prefix + " ";
        assertThat(Credentials.validPassword(input)).isTrue();
        assertThat(Credentials.validPassword(input + "x")).isFalse();
        assertThat(Credentials.validPassword("abcdefgh123\uD800")).isFalse();
        String hash = credentials.hash(input);
        assertThat(hash).hasSize(60).startsWith("$2a$12$");
        assertThat(credentials.matches(input, hash)).isTrue();
        assertThat(credentials.matches(prefix + "x", hash)).isFalse();
        assertThat(credentials.matches(input, null)).isFalse();
    }

    @Test void rateLimitWindowAndIsolation() {
        var now = new java.util.concurrent.atomic.AtomicLong();
        var clock = new Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { throw new UnsupportedOperationException(); }
            @Override public java.time.Instant instant() { return java.time.Instant.ofEpochMilli(now.get()); }
        };
        var limit = new LoginLimit(clock);
        var first = new LoginLimit.Key("alice", "one");
        for (int i = 1; i <= 5; i++) assertThat(limit.reserve(first).count()).isEqualTo(i);
        assertThat(limit.reserve(first)).isNull();
        assertThat(limit.reserve(new LoginLimit.Key("alice", "two"))).isNotNull();
        now.set(900_000L);
        assertThat(limit.reserve(first).count()).isOne();
        limit.clear(first);
        assertThat(limit.reserve(first).count()).isOne();
    }
}
