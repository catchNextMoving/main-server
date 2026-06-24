package wcwdfu.weasel.batch.binance.ingestion;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.dto.BinancePendingIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.BinancePeriodFilter;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class BinancePendingFileClaimServiceTest {

    private final MarketDataFileRepository dataFileRepository = mock(MarketDataFileRepository.class);
    private final BinancePendingFileClaimService service = new BinancePendingFileClaimService(dataFileRepository);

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
            )
        );
        when(dataFileRepository.claimQueueIds(
            List.of("DISCOVERED"),
            List.of("SPOT"),
            false,
            List.of("BTCUSDT"),
            false,
            List.of("USDT"),
            false,
            List.of("1h"),
            false,
            "MONTHLY",
            false,
            LocalDate.parse("2026-05-01"),
            LocalDate.parse("2026-06-01"),
            false,
            10
        )).thenReturn(List.of());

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
            )
        );
        when(dataFileRepository.claimQueueIds(
            List.of("DISCOVERED"),
            List.of("SPOT"),
            false,
            List.of("BTCUSDT"),
            false,
            List.of("USDT"),
            false,
            List.of("1h"),
            false,
            "DAILY",
            false,
            LocalDate.parse("2026-05-17"),
            LocalDate.parse("2026-05-18"),
            false,
            10
        )).thenReturn(List.of());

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
            eq(10)
        );
    }
}
