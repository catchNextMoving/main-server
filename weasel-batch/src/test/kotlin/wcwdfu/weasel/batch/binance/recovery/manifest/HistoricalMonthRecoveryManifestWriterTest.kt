package wcwdfu.weasel.batch.binance.recovery.manifest

import java.util.Optional

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceMarketSymbolResolver
import wcwdfu.weasel.batch.binance.infra.archive.BinancePublicDataUrlBuilder
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeaturePolicy
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.datafile.domain.MarketDataType
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryTask
import wcwdfu.weasel.market.recovery.infra.HistoricalMonthRecoveryTaskRepository
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Duration
import java.time.YearMonth
import java.util.*

class HistoricalMonthRecoveryManifestWriterTest {
    private val symbolResolver: BinanceMarketSymbolResolver =
        Mockito.mock<BinanceMarketSymbolResolver>(BinanceMarketSymbolResolver::class.java)
    private val dataFileRepository: MarketDataFileRepository = Mockito.mock<MarketDataFileRepository>(
        MarketDataFileRepository::class.java
    )
    private val taskRepository: HistoricalMonthRecoveryTaskRepository =
        Mockito.mock<HistoricalMonthRecoveryTaskRepository>(
            HistoricalMonthRecoveryTaskRepository::class.java
        )
    private val writer = HistoricalMonthRecoveryManifestWriter(
        symbolResolver,
        BinancePublicDataUrlBuilder(),
        dataFileRepository,
        taskRepository
    )

    @Test
    fun shouldNotCreateRecoveryTaskWhenAllMonthlyFilesWereAlreadyImported() {
        val request = request()
        val symbol: MarketSymbol = Mockito.mock<MarketSymbol>(MarketSymbol::class.java)
        org.mockito.kotlin.whenever(symbol.id).thenReturn(7L)
        org.mockito.kotlin.whenever(symbolResolver.findOrCreateHistorical(MarketType.SPOT, "BTCUSDT", "USDT"))
            .thenReturn(symbol)
        org.mockito.kotlin.whenever(
            dataFileRepository.findByMarketSymbolIdAndDataTypeAndIntervalAndPeriodTypeAndPeriodStart(
                org.mockito.kotlin.eq(7L),
                org.mockito.kotlin.eq(MarketDataType.KLINES),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.eq(MarketDataPeriodType.MONTHLY),
                org.mockito.kotlin.eq(request.targetMonth!!.atDay(1))
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            val file: MarketDataFile = Mockito.mock<MarketDataFile>(MarketDataFile::class.java)
            org.mockito.kotlin.whenever(file.status).thenReturn(MarketDataFileStatus.IMPORTED)
            Optional.of<MarketDataFile>(file)
        })
        org.mockito.kotlin.whenever(
            taskRepository.findByMarketSymbolIdAndTargetMonth(
                7L,
                request.targetMonth.atDay(1)
            )
        )
            .thenReturn(Optional.empty<HistoricalMonthRecoveryTask>())

        val result = writer.register(
            request,
            MarketType.SPOT,
            "BTCUSDT",
            "USDT",
            mutableSetOf<String>("5m", "1h", "1d")
        )

        Assertions.assertThat(result.taskId).isNull()
        Mockito.verify<HistoricalMonthRecoveryTaskRepository>(taskRepository, Mockito.never())
            .save<HistoricalMonthRecoveryTask>(
                org.mockito.kotlin.any<HistoricalMonthRecoveryTask>()
            )
    }

    private fun request(): HistoricalMonthRecoveryRequest {
        return HistoricalMonthRecoveryRequest(
            YearMonth.parse("2023-07"),
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>("BTCUSDT"),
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
