package wcwdfu.weasel.batch.search.feature;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class MultiScaleChartWindowFeatureCalculatorTest {

    private final MultiScaleChartWindowFeatureCalculator calculator = new MultiScaleChartWindowFeatureCalculator(
        new ChartWindowFeatureCalculator(),
        new MultiScaleChartWindowResampler()
    );

    @Test
    void calculateShouldAlwaysCreateVector384AndKeepRawMetadata() {
        List<ChartWindowFeatureCandle> candles = candles(144);

        MultiScaleChartWindowFeatureRow row = calculator.calculate(
            new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"),
            "1h",
            144,
            96,
            "chart-multi-scale-v1",
            candles
        );

        assertThat(row.rawWindowSize()).isEqualTo(144);
        assertThat(row.embeddingResolution()).isEqualTo(96);
        assertThat(row.embeddingLiteral().substring(1, row.embeddingLiteral().length() - 1).split(","))
            .hasSize(384);
        assertThat(row.totalQuoteVolume()).isEqualByComparingTo(
            candles.stream()
                .map(ChartWindowFeatureCandle::quoteAssetVolume)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
        );
    }

    private List<ChartWindowFeatureCandle> candles(int count) {
        Instant start = Instant.parse("2024-01-01T00:00:00Z");
        return java.util.stream.IntStream.range(0, count)
            .mapToObj(index -> {
                BigDecimal close = BigDecimal.valueOf(100 + Math.sin(index / 10.0) * 10.0);
                return new ChartWindowFeatureCandle(
                    start.plusSeconds(index * 3600L),
                    start.plusSeconds((index + 1) * 3600L - 1),
                    close.subtract(BigDecimal.ONE),
                    close.add(BigDecimal.ONE),
                    close.subtract(BigDecimal.valueOf(2)),
                    close,
                    BigDecimal.valueOf(1000 + index)
                );
            })
            .toList();
    }
}
