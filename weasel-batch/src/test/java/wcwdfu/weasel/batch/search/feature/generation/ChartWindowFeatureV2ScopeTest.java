package wcwdfu.weasel.batch.search.feature.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;

class ChartWindowFeatureV2ScopeTest {
    @Test
    void extendedV1WindowsDoNotRequireUnsupportedV2Tables() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        var writer = new ChartWindowFeatureWriter(jdbc);
        Instant start = Instant.parse("2024-01-01T00:00:00Z");
        Instant end = start.plusSeconds(86400L * 168);
        var row = new ChartWindowFeatureRow(1, "BINANCE", "SPOT", "BTCUSDT", "1d", 168,
            start, end, "chart-window-v1", "[1,2,3]", 1, 1,
            BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, 1, 1);
        when(jdbc.batchUpdate(any(String.class), any(BatchPreparedStatementSetter.class))).thenReturn(new int[] {1});

        assertThat(writer.writeAll(168, List.of(row))).isEqualTo(1);
        writer.deleteRange(168, 1, "1d", "chart-window-v1", new ChartWindowFeatureTargetRange(start, end, end, true));

        verify(jdbc).batchUpdate(argThat(statement -> statement.contains("chart_window_feature_fixed_168")), any(BatchPreparedStatementSetter.class));
        verify(jdbc, never()).batchUpdate(argThat(statement -> statement.contains("chart_window_price_feature")), any(BatchPreparedStatementSetter.class));
        verify(jdbc, never()).update(argThat(statement -> statement.contains("chart_window_price_feature")), any(Object[].class));
    }
}
