package dev.yunus.pocket;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.function.LongSupplier;

// One instance per sharing session. Reconnecting must not reset the retry limit.
final class TemporaryPassword {
    private static final int MAX_FAILURES = 5;
    private static final long COOLDOWN_MS = 60_000;
    private final LongSupplier clock;
    final String digits;
    private int failures;
    private long retryAt;

    TemporaryPassword(SecureRandom random, LongSupplier clock) {
        this.clock = clock;
        digits = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
    }

    synchronized boolean verify(String candidate) {
        long now = clock.getAsLong();
        if (now < retryAt)
            return false;
        if (candidate != null && candidate.length() == digits.length()
            && MessageDigest.isEqual(digits.getBytes(StandardCharsets.US_ASCII),
                candidate.getBytes(StandardCharsets.UTF_8))) {
            failures = 0;
            return true;
        }
        if (++failures >= MAX_FAILURES) {
            retryAt = now + COOLDOWN_MS;
            failures = 0;
        }
        return false;
    }
}
