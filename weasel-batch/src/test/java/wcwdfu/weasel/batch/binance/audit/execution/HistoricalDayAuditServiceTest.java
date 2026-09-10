package wcwdfu.weasel.batch.binance.audit.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.audit.HistoricalDayAuditRequest;
import wcwdfu.weasel.batch.binance.audit.HistoricalDayAuditResult;
import wcwdfu.weasel.batch.binance.infra.archive.BinanceHistoricalArchiveClient;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class HistoricalDayAuditServiceTest {

    private final BinanceHistoricalArchiveClient archiveClient = mock(BinanceHistoricalArchiveClient.class);
    private final HistoricalDayCandlePresenceReader candlePresenceReader =
        mock(HistoricalDayCandlePresenceReader.class);
    private final HistoricalDayAuditService service = new HistoricalDayAuditService(
        archiveClient,
        candlePresenceReader
    );

    @Test
    void shouldCountOnlyArchiveFilesMissingFromDatabaseWithoutRepairingSymbols() {
        LocalDate targetDay = LocalDate.parse("2023-08-15");
        when(archiveClient.listMonthlyKlineSymbols(MarketType.SPOT))
            .thenReturn(Set.of("BTCUSDT", "OLDUSDT", "ETHBTC"));
        when(archiveClient.dailyKlineZipExists(MarketType.SPOT, "BTCUSDT", targetDay)).thenReturn(true);
        when(archiveClient.dailyKlineZipExists(MarketType.SPOT, "OLDUSDT", targetDay)).thenReturn(true);
        when(candlePresenceReader.findPresentSymbols(targetDay))
            .thenReturn(Set.of(new HistoricalSymbolKey(MarketType.SPOT, "BTCUSDT")));

        HistoricalDayAuditResult result = service.audit(new HistoricalDayAuditRequest(
            targetDay,
            List.of(MarketType.SPOT),
            List.of("USDT"),
            2
        ));

        assertThat(result.archiveCatalogSymbolCount()).isEqualTo(2);
        assertThat(result.archiveAvailableSymbolCount()).isEqualTo(2);
        assertThat(result.databasePresentSymbolCount()).isEqualTo(1);
        assertThat(result.missingSymbolCount()).isEqualTo(1);
    }
}
