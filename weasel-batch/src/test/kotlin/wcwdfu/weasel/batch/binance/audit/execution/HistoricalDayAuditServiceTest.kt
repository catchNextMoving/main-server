package wcwdfu.weasel.batch.binance.audit.execution

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import wcwdfu.weasel.batch.binance.audit.HistoricalDayAuditRequest
import wcwdfu.weasel.batch.binance.infra.archive.BinanceHistoricalArchiveClient
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.LocalDate

class HistoricalDayAuditServiceTest {
    private val archiveClient: BinanceHistoricalArchiveClient =
        Mockito.mock<BinanceHistoricalArchiveClient>(BinanceHistoricalArchiveClient::class.java)
    private val candlePresenceReader: HistoricalDayCandlePresenceReader =
        Mockito.mock<HistoricalDayCandlePresenceReader>(HistoricalDayCandlePresenceReader::class.java)
    private val service = HistoricalDayAuditService(
        archiveClient,
        candlePresenceReader
    )

    @Test
    fun shouldCountOnlyArchiveFilesMissingFromDatabaseWithoutRepairingSymbols() {
        val targetDay = LocalDate.parse("2023-08-15")
        org.mockito.kotlin.whenever(archiveClient.listMonthlyKlineSymbols(MarketType.SPOT))
            .thenReturn(mutableSetOf<String>("BTCUSDT", "OLDUSDT", "ETHBTC"))
        org.mockito.kotlin.whenever(archiveClient.dailyKlineZipExists(MarketType.SPOT, "BTCUSDT", targetDay))
            .thenReturn(true)
        org.mockito.kotlin.whenever(archiveClient.dailyKlineZipExists(MarketType.SPOT, "OLDUSDT", targetDay))
            .thenReturn(true)
        org.mockito.kotlin.whenever(candlePresenceReader.findPresentSymbols(targetDay))
            .thenReturn(java.util.Set.of<HistoricalSymbolKey>(HistoricalSymbolKey(MarketType.SPOT, "BTCUSDT")))

        val result = service.audit(
            HistoricalDayAuditRequest(
                targetDay,
                java.util.List.of<MarketType>(MarketType.SPOT),
                mutableListOf<String>("USDT"),
                2
            )
        )

        Assertions.assertThat(result.archiveCatalogSymbolCount()).isEqualTo(2)
        Assertions.assertThat(result.archiveAvailableSymbolCount()).isEqualTo(2)
        Assertions.assertThat(result.databasePresentSymbolCount()).isEqualTo(1)
        Assertions.assertThat(result.missingSymbolCount()).isEqualTo(1)
    }
}
