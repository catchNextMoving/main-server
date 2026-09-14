package wcwdfu.weasel.batch.search.feature.generation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ChartWindowFeatureCompatibilityTest {
    @Test
    void allSupportedWindowsRetainBaselineVectorAndStatisticsExactly() throws Exception {
        var calculator = new ChartWindowFeatureCalculator();
        var symbol = new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (int size : ChartWindowFeaturePolicy.SUPPORTED_WINDOW_SIZES) {
            for (int scenario = 0; scenario < 8; scenario++) {
                var row = calculator.calculate(symbol, "1d", size, "chart-window-v1", candles(size, scenario));
                digest.update(row.toString().getBytes(StandardCharsets.UTF_8));
                digest.update((byte) '\n');
            }
        }
        // Captured from develop 6d893c0 before the performance changes (88 deterministic inputs).
        assertThat(HexFormat.of().formatHex(digest.digest()))
            .isEqualTo("33b3a1b72ffa8e5e68524d8af39995a8043e632b460f78395e9cc0b971b2ecad");
    }

    private List<ChartWindowFeatureCandle> candles(int size, int scenario) {
        Random random = new Random(7931L + scenario);
        Instant start = Instant.parse("2024-01-01T00:00:00Z");
        List<ChartWindowFeatureCandle> candles = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            BigDecimal open = BigDecimal.valueOf(100 + random.nextDouble() * 30);
            BigDecimal close = scenario == 0 ? BigDecimal.valueOf(100)
                : BigDecimal.valueOf(100 + random.nextDouble() * 30);
            BigDecimal high = open.max(close).add(BigDecimal.valueOf(random.nextDouble()));
            BigDecimal low = open.min(close).subtract(BigDecimal.valueOf(random.nextDouble()));
            BigDecimal volume = switch (scenario) {
                case 1 -> null;
                case 2 -> BigDecimal.ZERO;
                case 3 -> BigDecimal.valueOf(1e20 + random.nextDouble() * 1e15);
                case 4 -> BigDecimal.valueOf(random.nextDouble() * 1e-12);
                case 5 -> i == size - 1 ? BigDecimal.valueOf(1000000) : BigDecimal.ONE;
                default -> i % 7 == 0 ? null : BigDecimal.valueOf(random.nextDouble() * 10000);
            };
            if (scenario == 6) high = low = open = close;
            candles.add(new ChartWindowFeatureCandle(start.plusSeconds(i * 86400L),
                start.plusSeconds((i + 1L) * 86400).minusMillis(1), open, high, low, close, volume));
        }
        return candles;
    }
}
