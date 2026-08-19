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
            Map.of(),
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

    @Test
    void recordPersistsSuccessfulFilesAndDefersOnlyCheckErrorsWithoutConsumingMissingAttempt() {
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
            6,
            12,
            3,
            2
        );
        ReflectionTestUtils.setField(run, "id", 1L);
        DailyMarketDataSymbolRun symbolRun = new DailyMarketDataSymbolRun(run, symbol(), 2);
        DailyMarketDataExpectedFile ready = file(symbolRun, 10L, "5m");
        DailyMarketDataExpectedFile checkError = file(symbolRun, 11L, "1h");
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run));
        when(fileRepository.findAllByDailyRunIdOrderByIdAsc(1L))
            .thenReturn(List.of(ready, checkError));
        Instant checkedAt = Instant.parse("2026-08-14T11:00:00Z");

        DailyKlineSourceCheckResult result = writer.record(
            1L,
            Map.of(10L, new BinanceKlineFileAvailability(true, true)),
            Map.of(11L, "IllegalStateException: temporary network failure"),
            checkedAt,
            Duration.ofHours(1)
        );

        assertThat(result.status()).isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE);
        assertThat(result.sourceCheckAttemptCount()).isZero();
        assertThat(result.readyFileCount()).isEqualTo(1);
        assertThat(result.missingFileCount()).isZero();
        assertThat(result.checkErrorFileCount()).isEqualTo(1);
        assertThat(result.missingFiles()).isEmpty();
        assertThat(result.checkErrorFiles()).containsExactly(
            "SPOT:BTCUSDT:1h:IllegalStateException: temporary network failure"
        );
        assertThat(ready.getStatus()).isEqualTo(DailyMarketDataExpectedFileStatus.READY);
        assertThat(checkError.getStatus()).isEqualTo(DailyMarketDataExpectedFileStatus.CHECK_ERROR);
        assertThat(checkError.getCheckErrorMessage()).isEqualTo(
            "IllegalStateException: temporary network failure"
        );
        assertThat(symbolRun.getStatus()).isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE);
        assertThat(symbolRun.getSourceCheckAttemptCount()).isZero();
        assertThat(symbolRun.getCheckErrorFileCount()).isEqualTo(1);

        DailyKlineSourceCheckResult recovered = writer.record(
            1L,
            Map.of(11L, new BinanceKlineFileAvailability(true, true)),
            Map.of(),
            checkedAt.plus(Duration.ofHours(1)),
            Duration.ofHours(1)
        );

        assertThat(recovered.status()).isEqualTo(DailyMarketDataRunStatus.READY);
        assertThat(recovered.sourceCheckAttemptCount()).isEqualTo(1);
        assertThat(recovered.readyFileCount()).isEqualTo(2);
        assertThat(recovered.checkErrorFileCount()).isZero();
        assertThat(checkError.getStatus()).isEqualTo(DailyMarketDataExpectedFileStatus.READY);
        assertThat(checkError.getCheckErrorMessage()).isNull();
        assertThat(symbolRun.getStatus()).isEqualTo(DailyMarketDataRunStatus.READY);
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
