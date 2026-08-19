package wcwdfu.weasel.batch.binance.discovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineFileAvailability;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckResult;
import wcwdfu.weasel.batch.binance.infra.BinancePublicDataClient;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class DailyKlineSourceReadinessServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void checkRecordsAvailabilityReturnedByBoundedWorkers() {
        Fixture fixture = fixture();
        when(fixture.publicDataClient().checkDailyKlineFile(
            MarketType.SPOT,
            "BTCUSDT",
            "5m",
            LocalDate.parse("2026-08-13")
        )).thenReturn(new BinanceKlineFileAvailability(true, true));
        when(fixture.publicDataClient().checkDailyKlineFile(
            MarketType.SPOT,
            "BTCUSDT",
            "1h",
            LocalDate.parse("2026-08-13")
        )).thenReturn(new BinanceKlineFileAvailability(false, false));
        DailyKlineSourceCheckResult expected = new DailyKlineSourceCheckResult(
            1L,
            DailyMarketDataRunStatus.READY,
            1,
            6,
            18,
            1,
            1,
            0,
            0,
            List.of(),
            List.of()
        );
        when(fixture.checkWriter().record(anyLong(), any(), any(), any(), any())).thenReturn(expected);

        DailyKlineSourceCheckResult result = fixture.service().check(fixture.request());

        assertThat(result).isEqualTo(expected);
        ArgumentCaptor<Map<Long, BinanceKlineFileAvailability>> availabilityCaptor = ArgumentCaptor.forClass(
            Map.class
        );
        ArgumentCaptor<Map<Long, String>> errorCaptor = ArgumentCaptor.forClass(Map.class);
        verify(fixture.checkWriter()).record(
            org.mockito.ArgumentMatchers.eq(1L),
            availabilityCaptor.capture(),
            errorCaptor.capture(),
            any(),
            org.mockito.ArgumentMatchers.eq(Duration.ofHours(1))
        );
        assertThat(availabilityCaptor.getValue().get(10L).ready()).isTrue();
        assertThat(errorCaptor.getValue()).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void networkFailureIsRecordedSeparatelyWithoutDiscardingSuccessfulChecks() {
        Fixture fixture = fixture();
        when(fixture.publicDataClient().checkDailyKlineFile(
            MarketType.SPOT,
            "BTCUSDT",
            "5m",
            LocalDate.parse("2026-08-13")
        )).thenReturn(new BinanceKlineFileAvailability(true, true));
        when(fixture.publicDataClient().checkDailyKlineFile(
            MarketType.SPOT,
            "BTCUSDT",
            "1h",
            LocalDate.parse("2026-08-13")
        )).thenThrow(new IllegalStateException("temporary network failure"));
        DailyKlineSourceCheckResult expected = new DailyKlineSourceCheckResult(
            1L,
            DailyMarketDataRunStatus.WAITING_SOURCE,
            0,
            6,
            18,
            2,
            1,
            0,
            1,
            List.of(),
            List.of("SPOT:BTCUSDT:1h:IllegalStateException: temporary network failure")
        );
        when(fixture.checkWriter().record(anyLong(), any(), any(), any(), any())).thenReturn(expected);

        DailyKlineSourceCheckResult result = fixture.service().check(fixture.request());

        assertThat(result).isEqualTo(expected);
        ArgumentCaptor<Map<Long, BinanceKlineFileAvailability>> availabilityCaptor = ArgumentCaptor.forClass(
            Map.class
        );
        ArgumentCaptor<Map<Long, String>> errorCaptor = ArgumentCaptor.forClass(Map.class);
        verify(fixture.checkWriter()).record(
            org.mockito.ArgumentMatchers.eq(1L),
            availabilityCaptor.capture(),
            errorCaptor.capture(),
            any(),
            org.mockito.ArgumentMatchers.eq(Duration.ofHours(1))
        );
        assertThat(availabilityCaptor.getValue()).containsOnlyKeys(10L);
        assertThat(errorCaptor.getValue())
            .containsEntry(11L, "IllegalStateException: temporary network failure");
    }

    private Fixture fixture() {
        DailyKlineSourceManifestService manifestService = mock(DailyKlineSourceManifestService.class);
        DailyMarketDataExpectedFileRepository fileRepository = mock(DailyMarketDataExpectedFileRepository.class);
        BinancePublicDataClient publicDataClient = mock(BinancePublicDataClient.class);
        DailyKlineSourceCheckWriter checkWriter = mock(DailyKlineSourceCheckWriter.class);
        DailyKlineSourceReadinessService service = new DailyKlineSourceReadinessService(
            manifestService,
            fileRepository,
            publicDataClient,
            checkWriter,
            Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
        );
        DailyKlineSourceCheckRequest request = new DailyKlineSourceCheckRequest(
            LocalDate.parse("2026-08-13"),
            List.of(MarketType.SPOT),
            List.of(),
            List.of("USDT"),
            List.of("5m", "1h"),
            6,
            18,
            3,
            Duration.ofHours(1),
            2
        );
        DailyMarketDataRun run = new DailyMarketDataRun(
            request.targetDay(),
            request.scopeKey(),
            12,
            18,
            3,
            2
        );
        ReflectionTestUtils.setField(run, "id", 1L);
        DailyMarketDataSymbolRun symbolRun = symbolRun(run);
        DailyMarketDataExpectedFile fiveMinuteFile = file(symbolRun, 10L, "5m");
        DailyMarketDataExpectedFile hourlyFile = file(symbolRun, 11L, "1h");
        when(manifestService.getOrCreate(request)).thenReturn(run);
        when(fileRepository.findAllByDailyRunIdOrderByIdAsc(1L))
            .thenReturn(List.of(fiveMinuteFile, hourlyFile));
        return new Fixture(service, request, publicDataClient, checkWriter);
    }

    private DailyMarketDataSymbolRun symbolRun(DailyMarketDataRun run) {
        MarketSymbol symbol = new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        );
        return new DailyMarketDataSymbolRun(run, symbol, 2);
    }

    private DailyMarketDataExpectedFile file(
        DailyMarketDataSymbolRun symbolRun,
        Long id,
        String interval
    ) {
        DailyMarketDataExpectedFile file = new DailyMarketDataExpectedFile(
            symbolRun,
            interval,
            "https://data.binance.vision/BTCUSDT-" + interval + "-2026-08-13.zip"
        );
        ReflectionTestUtils.setField(file, "id", id);
        return file;
    }

    private record Fixture(
        DailyKlineSourceReadinessService service,
        DailyKlineSourceCheckRequest request,
        BinancePublicDataClient publicDataClient,
        DailyKlineSourceCheckWriter checkWriter
    ) {
    }
}
