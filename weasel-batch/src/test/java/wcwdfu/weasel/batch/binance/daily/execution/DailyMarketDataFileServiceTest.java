package wcwdfu.weasel.batch.binance.daily.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest;
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class DailyMarketDataFileServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-17T00:00:00Z");

    private final DailyMarketDataExpectedFileRepository expectedFileRepository = mock(
        DailyMarketDataExpectedFileRepository.class
    );
    private final MarketDataFileRepository dataFileRepository = mock(MarketDataFileRepository.class);
    private final DailyMarketDataFileService service = new DailyMarketDataFileService(
        expectedFileRepository,
        dataFileRepository,
        Clock.fixed(NOW, ZoneOffset.UTC)
    );

    @Test
    void claimShouldStartAFileLeaseAndIncrementAttempt() {
        MarketDataFile dataFile = dataFile();
        when(dataFileRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(dataFile));
        when(dataFileRepository.saveAndFlush(any(MarketDataFile.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        MarketDataFile claimed = service.claimForIngestion(1L, request());

        assertThat(claimed).isSameAs(dataFile);
        assertThat(dataFile.getStatus()).isEqualTo(MarketDataFileStatus.IMPORTING);
        assertThat(dataFile.getAttemptCount()).isEqualTo(1);
        assertThat(dataFile.getLeaseUntil()).isEqualTo(NOW.plus(Duration.ofHours(1)));
    }

    @Test
    void claimShouldNotStealAnActiveFileLease() {
        MarketDataFile dataFile = dataFile();
        Instant now = NOW;
        dataFile.markClaimed(now, now.plus(Duration.ofHours(1)));
        when(dataFileRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(dataFile));

        MarketDataFile claimed = service.claimForIngestion(1L, request());

        assertThat(claimed).isNull();
        assertThat(dataFile.getAttemptCount()).isEqualTo(1);
    }

    @Test
    void cumulativeAttemptCountShouldNotBlockANewDailyPipelinePass() {
        MarketDataFile dataFile = dataFile();
        Instant previousAttempt = NOW.minus(Duration.ofHours(2));
        for (int attempt = 0; attempt < 3; attempt++) {
            dataFile.markClaimed(previousAttempt, previousAttempt.plus(Duration.ofMinutes(30)));
            dataFile.markFailed("previous failure");
        }
        when(dataFileRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(dataFile));
        when(dataFileRepository.saveAndFlush(any(MarketDataFile.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        MarketDataFile claimed = service.claimForIngestion(1L, request());

        assertThat(claimed).isSameAs(dataFile);
        assertThat(dataFile.getStatus()).isEqualTo(MarketDataFileStatus.IMPORTING);
        assertThat(dataFile.getAttemptCount()).isEqualTo(4);
    }

    @Test
    void summarizeAddsImportedSourceCandleRowsAcrossFiles() {
        MarketDataFile fiveMinuteFile = dataFile();
        MarketDataFile hourlyFile = dataFile();
        Instant now = Instant.parse("2026-08-17T00:00:00Z");
        fiveMinuteFile.markClaimed(now, now.plus(Duration.ofMinutes(10)));
        fiveMinuteFile.markImported(288, 288);
        hourlyFile.markClaimed(now, now.plus(Duration.ofMinutes(10)));
        hourlyFile.markImported(24, 24);
        when(dataFileRepository.findAllById(List.of(1L, 2L)))
            .thenReturn(List.of(fiveMinuteFile, hourlyFile));

        DailyPipelineFileSummary summary = service.summarize(List.of(1L, 2L));

        assertThat(summary.importedFileCount()).isEqualTo(2);
        assertThat(summary.sourceCandleRowCount()).isEqualTo(312);
    }

    private DailyMarketDataPipelineRequest request() {
        return new DailyMarketDataPipelineRequest(
            new DailyKlineSourceCheckRequest(
                LocalDate.parse("2026-08-13"),
                List.of(MarketType.SPOT),
                List.of(),
                List.of("USDT"),
                List.of("5m", "1h", "1d"),
                12,
                18,
                3,
                Duration.ofHours(1),
                4
            ),
            2,
            Duration.ofHours(1),
            Duration.ofHours(6),
            List.of("1h"),
            List.of(24),
            "chart-window-v1"
        );
    }

    private MarketDataFile dataFile() {
        MarketSymbol symbol = new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        );
        return new MarketDataFile(
            symbol,
            MarketDataType.KLINES,
            "1h",
            MarketDataPeriodType.DAILY,
            LocalDate.parse("2026-08-13"),
            "https://data.binance.vision/BTCUSDT-1h-2026-08-13.zip"
        );
    }
}
