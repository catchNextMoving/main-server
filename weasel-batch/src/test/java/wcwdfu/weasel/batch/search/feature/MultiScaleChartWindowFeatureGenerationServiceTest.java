package wcwdfu.weasel.batch.search.feature;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import wcwdfu.weasel.batch.search.dto.ChartWindowFeatureGenerationResult;
import wcwdfu.weasel.batch.search.dto.MultiScaleChartWindowFeatureGenerationRequest;

class MultiScaleChartWindowFeatureGenerationServiceTest {

    @Test
    void generateShouldCreateMultiScaleWindow() {
        CapturingWriter writer = new CapturingWriter();
        MultiScaleChartWindowFeatureGenerationService service = service(candles(48, false), writer);

        ChartWindowFeatureGenerationResult result = service.generate(request());

        assertThat(result.generatedWindowCount()).isEqualTo(1L);
        assertThat(result.affectedRowCount()).isEqualTo(1L);
        assertThat(writer.rows()).singleElement().satisfies(row -> {
            assertThat(row.rawWindowSize()).isEqualTo(48);
            assertThat(row.embeddingResolution()).isEqualTo(96);
        });
    }

    @Test
    void generateShouldNotTreatMissingCandleAsContinuousWindow() {
        CapturingWriter writer = new CapturingWriter();
        MultiScaleChartWindowFeatureGenerationService service = service(candles(48, true), writer);

        ChartWindowFeatureGenerationResult result = service.generate(request());

        assertThat(result.generatedWindowCount()).isZero();
        assertThat(writer.rows()).isEmpty();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private MultiScaleChartWindowFeatureGenerationService service(
        List<ChartWindowFeatureCandle> candles,
        MultiScaleChartWindowFeatureWriter writer
    ) {
        NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(Map.class), any(RowMapper.class)))
            .thenAnswer(invocation -> {
                String sql = invocation.getArgument(0, String.class);
                if (sql.contains("from market_symbol")) {
                    return List.of(new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"));
                }
                if (sql.contains("limit 1")) {
                    return List.of(Instant.parse("2024-01-01T00:00:00Z"));
                }
                return candles;
            });
        return new MultiScaleChartWindowFeatureGenerationService(
            jdbcTemplate,
            new MultiScaleChartWindowFeatureCalculator(
                new ChartWindowFeatureCalculator(),
                new MultiScaleChartWindowResampler()
            ),
            writer
        );
    }

    private MultiScaleChartWindowFeatureGenerationRequest request() {
        return new MultiScaleChartWindowFeatureGenerationRequest(
            List.of(),
            List.of(),
            List.of(),
            List.of("1h"),
            List.of(48),
            96,
            1,
            "chart-multi-scale-v1",
            Instant.parse("2024-01-01T00:00:00Z"),
            Instant.parse("2024-02-01T00:00:00Z")
        );
    }

    private List<ChartWindowFeatureCandle> candles(int count, boolean includeGap) {
        List<ChartWindowFeatureCandle> candles = new ArrayList<>();
        Instant start = Instant.parse("2024-01-01T00:00:00Z");
        for (int index = 0; index < count; index++) {
            long gapOffset = includeGap && index >= 24 ? 1L : 0L;
            Instant openTime = start.plusSeconds((index + gapOffset) * 3600L);
            BigDecimal close = BigDecimal.valueOf(100 + index);
            candles.add(new ChartWindowFeatureCandle(
                openTime,
                openTime.plusSeconds(3599L),
                close.subtract(BigDecimal.ONE),
                close.add(BigDecimal.ONE),
                close.subtract(BigDecimal.valueOf(2)),
                close,
                BigDecimal.valueOf(1000 + index)
            ));
        }
        return candles;
    }

    private static final class CapturingWriter extends MultiScaleChartWindowFeatureWriter {

        private final List<MultiScaleChartWindowFeatureRow> rows = new ArrayList<>();

        CapturingWriter() {
            super(null);
        }

        @Override
        int insertAll(List<MultiScaleChartWindowFeatureRow> rows) {
            this.rows.addAll(rows);
            return rows.size();
        }

        @Override
        int countExisting(
            long marketSymbolId,
            String interval,
            int rawWindowSize,
            int embeddingResolution,
            String featureVersion,
            Instant startTime,
            Instant endTime
        ) {
            return 0;
        }

        List<MultiScaleChartWindowFeatureRow> rows() {
            return rows;
        }
    }
}
