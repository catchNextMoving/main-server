package wcwdfu.weasel.batch.binance.discovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineFileAvailability;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckResult;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFileStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class DailyKlineSourceCheckWriterTest {

    @Test
    void recordRaisesWarningWhenWarningAttemptStillHasMissingChecksum() {
        DailyMarketDataRunRepository runRepository = mock(DailyMarketDataRunRepository.class);
        DailyMarketDataExpectedFileRepository fileRepository = mock(DailyMarketDataExpectedFileRepository.class);
        DailyMarketDataSymbolRunRepository symbolRunRepository = mock(DailyMarketDataSymbolRunRepository.class);
        DailyKlineSourceCheckWriter writer = new DailyKlineSourceCheckWriter(
            runRepository,
            fileRepository,
            symbolRunRepository
        );
        DailyMarketDataRun run = new DailyMarketDataRun(
            LocalDate.parse("2026-08-13"),
            "scope",
            1,
            18,
            3,
            2
        );
        ReflectionTestUtils.setField(run, "id", 1L);
        MarketSymbol symbol = symbol();
        DailyMarketDataSymbolRun symbolRun = new DailyMarketDataSymbolRun(run, symbol, 2);
        DailyMarketDataExpectedFile ready = file(symbolRun, 10L, "5m");
        DailyMarketDataExpectedFile missingChecksum = file(symbolRun, 11L, "1h");
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run));
        when(fileRepository.findAllByDailyRunIdOrderByIdAsc(1L))
            .thenReturn(List.of(ready, missingChecksum));

        DailyKlineSourceCheckResult result = writer.record(
            1L,
            Map.of(
                10L, new BinanceKlineFileAvailability(true, true),
                11L, new BinanceKlineFileAvailability(true, false)
            ),
            Instant.parse("2026-08-14T11:00:00Z"),
            Duration.ofHours(1)
        );

        assertThat(result.status()).isEqualTo(DailyMarketDataRunStatus.SOURCE_NOT_READY);
        assertThat(result.readyFileCount()).isEqualTo(1);
        assertThat(result.missingFileCount()).isEqualTo(1);
        assertThat(result.missingFiles()).containsExactly("SPOT:BTCUSDT:1h:MISSING_CHECKSUM");
        assertThat(ready.getStatus()).isEqualTo(DailyMarketDataExpectedFileStatus.READY);
        assertThat(missingChecksum.getStatus()).isEqualTo(DailyMarketDataExpectedFileStatus.MISSING_CHECKSUM);
        assertThat(symbolRun.getStatus()).isEqualTo(DailyMarketDataRunStatus.SOURCE_NOT_READY);
        assertThat(symbolRun.getReadyFileCount()).isEqualTo(1);
        assertThat(symbolRun.getMissingFileCount()).isEqualTo(1);
    }

    private MarketSymbol symbol() {
        return new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        );
    }

    private DailyMarketDataExpectedFile file(DailyMarketDataSymbolRun symbolRun, Long id, String interval) {
        DailyMarketDataExpectedFile file = new DailyMarketDataExpectedFile(
            symbolRun,
            interval,
            "https://data.binance.vision/BTCUSDT-" + interval + "-2026-08-13.zip"
        );
        ReflectionTestUtils.setField(file, "id", id);
        return file;
    }
}
