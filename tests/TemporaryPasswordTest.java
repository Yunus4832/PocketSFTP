package dev.yunus.pocket;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

// Run with java -ea. No Android SDK or SSH server required.
public final class TemporaryPasswordTest {
    private static TemporaryPassword sample(int value, AtomicLong time) {
        return new TemporaryPassword(new SecureRandom() {
            @Override
            public int nextInt(int bound) {
                assert bound == 1_000_000;
                return value;
            }
        }, time::get);
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.forLanguageTag("ar-EG"));
        AtomicLong time = new AtomicLong(123);
        assert sample(0, time).digits.equals("000000");
        assert sample(999999, time).digits.equals("999999");
        TemporaryPassword pin = sample(123, time);
        assert pin.digits.equals("000123");
        for (String bad : new String[] {"123", "000123 ", "000124", "０００１２３"})
            assert !pin.verify(bad);
        assert pin.verify("000123");
        assert pin.verify("000123");
        for (int i = 0; i < 4; i++) assert !pin.verify("123456");
        assert pin.verify("000123");
        IntStream.range(0, 5).parallel().forEach(i -> { assert !pin.verify("654321"); });
        assert !pin.verify("000123");
        time.addAndGet(59_999);
        assert !pin.verify("000123");
        time.incrementAndGet();
        assert pin.verify("000123");
        TemporaryPassword next = sample(987654, time);
        assert !next.verify("000123");
        assert next.verify("987654");
    }
}
