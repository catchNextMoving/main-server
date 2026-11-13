package wcwdfu.weasel.market.collection

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFileStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Instant
import java.time.LocalDate

class DailyMarketDataExpectedFileTest {
    @Test
    fun availabilityRequiresBothZipAndChecksum() {
        val file = file()
        val checkedAt = Instant.parse("2026-08-14T11:00:00Z")

        file.recordAvailability(false, false, checkedAt)
        Assertions.assertThat<DailyMarketDataExpectedFileStatus?>(file.status).isEqualTo(
            DailyMarketDataExpectedFileStatus.MISSING_ZIP
        )

        file.recordAvailability(true, false, checkedAt)
        Assertions.assertThat<DailyMarketDataExpectedFileStatus?>(file.status).isEqualTo(
            DailyMarketDataExpectedFileStatus.MISSING_CHECKSUM
        )

        file.recordAvailability(true, true, checkedAt)
        Assertions.assertThat<DailyMarketDataExpectedFileStatus?>(file.status).isEqualTo(
            DailyMarketDataExpectedFileStatus.READY
        )
    }

    private fun file(): DailyMarketDataExpectedFile {
        val run = DailyMarketDataRun(
            LocalDate.parse("2026-08-13"),
            "scope",
            12,
            18,
            3,
            1
        )
        val symbol = MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        )
        val symbolRun = DailyMarketDataSymbolRun(run, symbol, 1)
        return DailyMarketDataExpectedFile(
            symbolRun,
            "5m",
            "https://data.binance.vision/BTCUSDT-5m-2026-08-13.zip"
        )
    }
}
