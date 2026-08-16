package wcwdfu.weasel.batch.binance.discovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.batch.binance.infra.BinancePublicDataUrlBuilder;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;

class DailyKlineSourceManifestServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void getOrCreateFreezesEverySymbolAndIntervalIntoManifest() {
        DailyMarketDataRunRepository runRepository = mock(DailyMarketDataRunRepository.class);
        DailyMarketDataExpectedFileRepository fileRepository = mock(DailyMarketDataExpectedFileRepository.class);
        DailyMarketDataSymbolRunRepository symbolRunRepository = mock(DailyMarketDataSymbolRunRepository.class);
        MarketSymbolRepository symbolRepository = mock(MarketSymbolRepository.class);
        DailyKlineSourceManifestService service = new DailyKlineSourceManifestService(
            runRepository,
            fileRepository,
            symbolRunRepository,
            symbolRepository,
            new BinancePublicDataUrlBuilder()
        );
        DailyKlineSourceCheckRequest request = request();
        when(runRepository.findByTargetDayAndScopeKey(request.targetDay(), request.scopeKey()))
            .thenReturn(Optional.empty());
        when(symbolRepository.findDailyCollectionCandidates(any(), any(), anyBoolean(), any(), any(), any()))
            .thenReturn(List.of(symbol(MarketType.SPOT, "BTCUSDT"), symbol(MarketType.USD_M_FUTURES, "ETHUSDT")));
        when(runRepository.saveAndFlush(any(DailyMarketDataRun.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        when(symbolRunRepository.saveAllAndFlush(anyList()))
            .thenAnswer(invocation -> invocation.getArgument(0));

        DailyMarketDataRun run = service.getOrCreate(request);

        assertThat(run.getExpectedFileCount()).isEqualTo(6);
        ArgumentCaptor<List<DailyMarketDataExpectedFile>> filesCaptor = ArgumentCaptor.forClass(List.class);
        verify(fileRepository).saveAll(filesCaptor.capture());
        assertThat(filesCaptor.getValue()).hasSize(6);
        assertThat(filesCaptor.getValue())
            .extracting(DailyMarketDataExpectedFile::getSourceUrl)
            .contains(
                "https://data.binance.vision/data/spot/daily/klines/BTCUSDT/5m/BTCUSDT-5m-2026-08-13.zip",
                "https://data.binance.vision/data/futures/um/daily/klines/ETHUSDT/1d/ETHUSDT-1d-2026-08-13.zip"
            );
        verify(symbolRepository).findDailyCollectionCandidates(
            any(),
            eq(List.of("BTCUSDT", "ETHUSDT")),
            eq(false),
            any(),
            any(),
            any()
        );
    }

    private DailyKlineSourceCheckRequest request() {
        return new DailyKlineSourceCheckRequest(
            LocalDate.parse("2026-08-13"),
            List.of(MarketType.SPOT, MarketType.USD_M_FUTURES),
            List.of("BTCUSDT", "ETHUSDT"),
            List.of("USDT"),
            List.of("5m", "1h", "1d"),
            12,
            18,
            3,
            Duration.ofHours(1),
            4
        );
    }

    private MarketSymbol symbol(MarketType marketType, String symbol) {
        MarketSymbol marketSymbol = new MarketSymbol(
            Exchange.BINANCE,
            marketType,
            symbol,
            symbol.replace("USDT", ""),
            "USDT",
            MarketSymbolStatus.TRADING
        );
        ReflectionTestUtils.setField(marketSymbol, "id", marketType == MarketType.SPOT ? 1L : 2L);
        return marketSymbol;
    }
}
