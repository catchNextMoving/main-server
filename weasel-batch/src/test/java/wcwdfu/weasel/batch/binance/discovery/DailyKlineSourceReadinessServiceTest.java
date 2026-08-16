package wcwdfu.weasel.batch.binance.discovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.Duration;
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
        DailyKlineSourceCheckResult expected = new DailyKlineSourceCheckResult(
            1L,
            DailyMarketDataRunStatus.READY,
            1,
            6,
            18,
            1,
            1,
            0,
            List.of()
        );
        when(fixture.checkWriter().record(anyLong(), any(), any(), any())).thenReturn(expected);

        DailyKlineSourceCheckResult result = fixture.service().check(fixture.request());

        assertThat(result).isEqualTo(expected);
        ArgumentCaptor<Map<Long, BinanceKlineFileAvailability>> availabilityCaptor = ArgumentCaptor.forClass(
            Map.class
        );
        verify(fixture.checkWriter()).record(
            org.mockito.ArgumentMatchers.eq(1L),
            availabilityCaptor.capture(),
            any(),
            org.mockito.ArgumentMatchers.eq(Duration.ofHours(1))
        );
        assertThat(availabilityCaptor.getValue().get(10L).ready()).isTrue();
    }

    @Test
    void networkFailureDoesNotConsumeSourceCheckAttempt() {
        Fixture fixture = fixture();
        when(fixture.publicDataClient().checkDailyKlineFile(any(), any(), any(), any()))
            .thenThrow(new IllegalStateException("temporary network failure"));

        assertThatThrownBy(() -> fixture.service().check(fixture.request()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Failed to check Binance daily source readiness.")
            .hasRootCauseMessage("temporary network failure");

        verify(fixture.checkWriter(), never()).record(anyLong(), any(), any(), any());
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
            checkWriter
        );
        DailyKlineSourceCheckRequest request = new DailyKlineSourceCheckRequest(
            LocalDate.parse("2026-08-13"),
            List.of(MarketType.SPOT),
            List.of(),
            List.of("USDT"),
            List.of("5m"),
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
            1
        );
        ReflectionTestUtils.setField(run, "id", 1L);
        DailyMarketDataExpectedFile file = file(run);
        when(manifestService.getOrCreate(request)).thenReturn(run);
        when(fileRepository.findAllByDailyRunIdOrderByIdAsc(1L)).thenReturn(List.of(file));
        return new Fixture(service, request, publicDataClient, checkWriter);
    }

    private DailyMarketDataExpectedFile file(DailyMarketDataRun run) {
        MarketSymbol symbol = new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        );
        DailyMarketDataSymbolRun symbolRun = new DailyMarketDataSymbolRun(run, symbol, 1);
        DailyMarketDataExpectedFile file = new DailyMarketDataExpectedFile(
            symbolRun,
            "5m",
            "https://data.binance.vision/BTCUSDT-5m-2026-08-13.zip"
        );
        ReflectionTestUtils.setField(file, "id", 10L);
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
