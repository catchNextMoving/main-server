package wcwdfu.weasel.batch.binance.recovery.manifest

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import wcwdfu.weasel.batch.binance.infra.archive.BinanceHistoricalArchiveClient
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeaturePolicy
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Duration
import java.time.YearMonth

class HistoricalMonthRecoveryManifestServiceTest {
    private val archiveClient: BinanceHistoricalArchiveClient =
        Mockito.mock<BinanceHistoricalArchiveClient>(BinanceHistoricalArchiveClient::class.java)
    private val writer: HistoricalMonthRecoveryManifestWriter =
        Mockito.mock<HistoricalMonthRecoveryManifestWriter>(HistoricalMonthRecoveryManifestWriter::class.java)
    private val service = HistoricalMonthRecoveryManifestService(
        archiveClient,
        writer
    )

    @Test
    fun shouldCheckMonthlyFilesOnceAndCreateOnlyMissingRecoveryTask() {
        val request = request()
        org.mockito.kotlin.whenever(archiveClient.listMonthlyKlineSymbols(MarketType.SPOT))
            .thenReturn(mutableSetOf<String>("OLDUSDT", "NOJULYUSDT", "ETHBTC"))
        for (interval in mutableListOf<String>("5m", "1h", "1d")) {
            org.mockito.kotlin.whenever(
                archiveClient.monthlyKlineZipExists(
                    MarketType.SPOT,
                    "OLDUSDT",
                    interval,
                    request.targetMonth!!
                )
            ).thenReturn(true)
        }
        org.mockito.kotlin.whenever(
            writer.register(
                request,
                MarketType.SPOT,
                "OLDUSDT",
                "USDT",
                mutableSetOf<String>("5m", "1h", "1d")
            )
        ).thenReturn(HistoricalMonthRecoveryTaskRegistration(41L, true, false))

        val result = service.prepare(request)

        Assertions.assertThat(result.catalogSymbolCount).isEqualTo(2)
        Assertions.assertThat(result.monthSourceSymbolCount).isEqualTo(1)
        Assertions.assertThat<Long?>(result.taskIds).containsExactly(41L)
        Mockito.verify<HistoricalMonthRecoveryManifestWriter>(writer).register(
            request,
            MarketType.SPOT,
            "OLDUSDT",
            "USDT",
            mutableSetOf<String>("5m", "1h", "1d")
        )
    }

    private fun request(): HistoricalMonthRecoveryRequest {
        return HistoricalMonthRecoveryRequest(
            YearMonth.parse("2023-07"),
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>(),
            mutableListOf<String>("USDT"),
            null,
            2,
            1,
            2,
            3,
            Duration.ofMinutes(10),
            Duration.ofMinutes(30),
            ChartWindowFeaturePolicy.SUPPORTED_INTERVALS,
            ChartWindowFeaturePolicy.DEFAULT_WINDOW_SIZES,
            "chart-window-v1"
        )
    }
}
