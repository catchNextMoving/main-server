package wcwdfu.weasel.batch.search.feature.generation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChartWindowFeatureCalculatorTest {

    private final ChartWindowFeatureCalculator calculator = new ChartWindowFeatureCalculator();

    @Test
    void calculateShouldCreateFourValuesPerCandle() {
        ChartWindowFeatureRow row = calculator.calculate(
            new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"),
            "1h",
            12,
            "chart-window-v1",
            candles(12)
        );

        assertThat(row.windowSize()).isEqualTo(12);
        assertThat(row.embeddingLiteral()).startsWith("[").endsWith("]");
        assertThat(row.embeddingLiteral().substring(1, row.embeddingLiteral().length() - 1).split(","))
            .hasSize(48);
        assertThat(row.priceChangePct()).isGreaterThan(0.0);
        assertThat(row.volatility()).isGreaterThanOrEqualTo(0.0);
        assertThat(row.volumeSpikeRatio()).isGreaterThan(0.0);
    }

    @Test
    void calculateShouldCreateExtendedWindowEmbeddingDimension() {
        ChartWindowFeatureRow row = calculator.calculate(
            new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"),
            "1d",
            240,
            "chart-window-v1",
            candles(240)
        );

        assertThat(row.embeddingLiteral().substring(1, row.embeddingLiteral().length() - 1).split(","))
            .hasSize(960);
    }

    @Test
    void calculateShouldUseNeutralPriceLevelWhenWindowHasFlatClosePrices() {
        List<ChartWindowFeatureCandle> candles = new ArrayList<>();
        Instant start = Instant.parse("2024-01-01T00:00:00Z");
        for (int i = 0; i < 12; i++) {
            candles.add(new ChartWindowFeatureCandle(
                start.plusSeconds(i * 3600L),
                start.plusSeconds((i + 1) * 3600L - 1),
                BigDecimal.valueOf(100),
                BigDecimal.valueOf(101),
                BigDecimal.valueOf(99),
                BigDecimal.valueOf(100),
                BigDecimal.valueOf(1000)
            ));
        }

        ChartWindowFeatureRow row = calculator.calculate(
            new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"),
            "1h",
            12,
            "chart-window-v1",
            candles
        );

        assertThat(row.embeddingLiteral()).startsWith("[0.5,");
        assertThat(row.priceChangePct()).isEqualTo(0.0);
        assertThat(row.volatility()).isEqualTo(0.0);
    }

    private List<ChartWindowFeatureCandle> candles(int count) {
        List<ChartWindowFeatureCandle> candles = new ArrayList<>();
        Instant start = Instant.parse("2024-01-01T00:00:00Z");
        for (int i = 0; i < count; i++) {
            BigDecimal open = BigDecimal.valueOf(100 + i);
            BigDecimal close = BigDecimal.valueOf(101 + i);
            candles.add(new ChartWindowFeatureCandle(
                start.plusSeconds(i * 3600L),
                start.plusSeconds((i + 1) * 3600L - 1),
                open,
                close.add(BigDecimal.ONE),
                open.subtract(BigDecimal.ONE),
                close,
                BigDecimal.valueOf(1000 + i * 10L)
            ));
        }
        return candles;
    }
}
