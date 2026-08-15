package wcwdfu.weasel.batch.binance.aggregation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import wcwdfu.weasel.batch.binance.dto.BinancePeriodFilter;
import wcwdfu.weasel.batch.binance.dto.KlineCandleAggregationRequest;
import wcwdfu.weasel.market.candle.domain.KlineInterval;
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class KlineCandleAggregationServiceTest {

    private final NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
    private final KlineIntervalRepository intervalRepository = mock(KlineIntervalRepository.class);
    private final KlineCandleAggregationService service = new KlineCandleAggregationService(
        jdbcTemplate,
        intervalRepository
    );

    @Test
    void dailyWeeklyAggregationShouldReadTheWholeBucketAcrossDayBoundaries() {
        when(intervalRepository.findById("1d"))
            .thenReturn(Optional.of(new KlineInterval("1d", 1440, true)));
        when(intervalRepository.findById("1w"))
            .thenReturn(Optional.of(new KlineInterval("1w", 10080, true)));
        when(jdbcTemplate.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);
        KlineCandleAggregationRequest request = new KlineCandleAggregationRequest(
            List.of(MarketType.SPOT),
            List.of("BTCUSDT"),
            List.of("USDT"),
            "1d",
            List.of("1w"),
            new BinancePeriodFilter(
                MarketDataPeriodType.DAILY,
                null,
                null,
                LocalDate.parse("2026-05-20"),
                LocalDate.parse("2026-05-20")
            )
        );

        service.aggregate(request);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> parametersCaptor = ArgumentCaptor.forClass(
            MapSqlParameterSource.class
        );
        verify(jdbcTemplate).update(sqlCaptor.capture(), parametersCaptor.capture());
        MapSqlParameterSource parameters = parametersCaptor.getValue();

        assertThat(asInstant(parameters, "rangeStartTime")).isEqualTo(Instant.parse("2026-05-20T00:00:00Z"));
        assertThat(asInstant(parameters, "rangeEndTime")).isEqualTo(Instant.parse("2026-05-21T00:00:00Z"));
        assertThat(asInstant(parameters, "sourceStartTime")).isEqualTo(Instant.parse("2026-05-14T00:00:00Z"));
        assertThat(asInstant(parameters, "sourceEndTime")).isEqualTo(Instant.parse("2026-05-27T00:00:00Z"));
        assertThat(parameters.getValue("expectedSourceCount")).isEqualTo(7);
        assertThat(sqlCaptor.getValue())
            .contains("bucket_open_time < :rangeEndTime")
            .contains("bucket_open_time + (:targetSeconds * interval '1 second') > :rangeStartTime");
    }

    private Instant asInstant(MapSqlParameterSource parameters, String name) {
        return ((Timestamp) parameters.getValue(name)).toInstant();
    }
}
