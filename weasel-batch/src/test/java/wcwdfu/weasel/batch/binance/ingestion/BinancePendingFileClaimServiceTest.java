package wcwdfu.weasel.batch.binance.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.dto.BinancePendingIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.BinancePeriodFilter;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class BinancePendingFileClaimServiceTest {

    private final MarketDataFileRepository dataFileRepository = mock(MarketDataFileRepository.class);
    private final BinancePendingFileClaimService service = new BinancePendingFileClaimService(
        dataFileRepository,
        Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
    );

    @Test
    void claimShouldPassMonthRangeToRepository() {
        BinancePendingIngestionRequest request = new BinancePendingIngestionRequest(
            100,
            10,
            List.of(MarketDataFileStatus.DISCOVERED),
            List.of(MarketType.SPOT),
            List.of("BTCUSDT"),
            List.of("USDT"),
            List.of("1h"),
            new BinancePeriodFilter(
                MarketDataPeriodType.MONTHLY,
                YearMonth.of(2026, 5),
                YearMonth.of(2026, 5),
                null,
                null
            ),
            3,
            Duration.ofMinutes(60),
            Duration.ofMinutes(30)
        );

        service.claim(request, List.of("1h"), 10);

        verify(dataFileRepository).claimQueueIds(
            eq(List.of("DISCOVERED")),
            eq(List.of("SPOT")),
            eq(false),
            eq(List.of("BTCUSDT")),
            eq(false),
            eq(List.of("USDT")),
            eq(false),
            eq(List.of("1h")),
            eq(false),
            eq("MONTHLY"),
            eq(false),
            eq(LocalDate.parse("2026-05-01")),
            eq(LocalDate.parse("2026-06-01")),
            eq(false),
            any(Instant.class),
            eq(3),
            eq(10)
        );
    }

    @Test
    void claimShouldPassDayRangeToRepository() {
        BinancePendingIngestionRequest request = new BinancePendingIngestionRequest(
            100,
            10,
            List.of(MarketDataFileStatus.DISCOVERED),
            List.of(MarketType.SPOT),
            List.of("BTCUSDT"),
            List.of("USDT"),
            List.of("1h"),
            new BinancePeriodFilter(
                MarketDataPeriodType.DAILY,
                null,
                null,
                LocalDate.parse("2026-05-17"),
                LocalDate.parse("2026-05-17")
            ),
            3,
            Duration.ofMinutes(60),
            Duration.ofMinutes(30)
        );

        service.claim(request, List.of("1h"), 10);

        verify(dataFileRepository).claimQueueIds(
            eq(List.of("DISCOVERED")),
            eq(List.of("SPOT")),
            eq(false),
            eq(List.of("BTCUSDT")),
            eq(false),
            eq(List.of("USDT")),
            eq(false),
            eq(List.of("1h")),
            eq(false),
            eq("DAILY"),
            eq(false),
            eq(LocalDate.parse("2026-05-17")),
            eq(LocalDate.parse("2026-05-18")),
            eq(false),
            any(Instant.class),
            eq(3),
            eq(10)
        );
    }

    @Test
    void expiredLeaseAtMaximumAttemptsShouldBecomeTerminalFailure() {
        BinancePendingIngestionRequest request = new BinancePendingIngestionRequest(
            100,
            1,
            List.of(MarketDataFileStatus.DISCOVERED, MarketDataFileStatus.FAILED),
            List.of(MarketType.SPOT),
            List.of(),
            List.of("USDT"),
            List.of("1h"),
            new BinancePeriodFilter(
                MarketDataPeriodType.DAILY,
                null,
                null,
                LocalDate.parse("2026-05-17"),
                LocalDate.parse("2026-05-17")
            ),
            3,
            Duration.ofMinutes(60),
            Duration.ofMinutes(30)
        );
        MarketDataFile dataFile = dataFile();
        Instant firstClaim = Instant.parse("2026-05-17T00:00:00Z");
        for (int attempt = 0; attempt < 3; attempt++) {
            Instant claimedAt = firstClaim.plus(Duration.ofHours(attempt * 2L));
            dataFile.markClaimed(claimedAt, claimedAt.plus(Duration.ofHours(1)));
            if (attempt < 2) {
                dataFile.markFailed("temporary error");
            }
        }

        boolean shouldIngest = service.recoverOrClaim(
            dataFile,
            request,
            firstClaim.plus(Duration.ofHours(6))
        );

        assertThat(shouldIngest).isFalse();
        assertThat(dataFile.getStatus()).isEqualTo(MarketDataFileStatus.FAILED);
        assertThat(dataFile.getLeaseUntil()).isNull();
        assertThat(dataFile.getAttemptCount()).isEqualTo(3);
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
            LocalDate.parse("2026-05-17"),
            "https://data.binance.vision/BTCUSDT-1h-2026-05-17.zip"
        );
    }
}
