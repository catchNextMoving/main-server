package wcwdfu.weasel.batch.binance.recovery.manifest

import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceMarketSymbolResolver
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.batch.binance.infra.archive.BinancePublicDataUrlBuilder
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.datafile.domain.MarketDataType
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryTask
import wcwdfu.weasel.market.recovery.infra.HistoricalMonthRecoveryTaskRepository
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.util.function.Supplier

@Component
class HistoricalMonthRecoveryManifestWriter(
    private val marketSymbolResolver: BinanceMarketSymbolResolver,
    private val urlBuilder: BinancePublicDataUrlBuilder,
    private val dataFileRepository: MarketDataFileRepository,
    private val taskRepository: HistoricalMonthRecoveryTaskRepository
) {

    @Transactional
    fun register(
        request: HistoricalMonthRecoveryRequest,
        marketType: MarketType?,
        symbol: String,
        quoteAsset: String,
        availableIntervals: MutableSet<String>
    ): HistoricalMonthRecoveryTaskRegistration {
        val marketSymbol = marketSymbolResolver.findOrCreateHistorical(marketType!!, symbol, quoteAsset)
        val periodStart = request.targetMonth!!.atDay(1)
        val files: MutableList<MarketDataFile> = ArrayList<MarketDataFile>()
        for (interval in BinanceJobProperties.TARGET_INTERVALS) {
            if (!availableIntervals.contains(interval)) continue
            files.add(
                dataFileRepository
                    .findByMarketSymbolIdAndDataTypeAndIntervalAndPeriodTypeAndPeriodStart(
                        marketSymbol.id,
                        MarketDataType.KLINES,
                        interval,
                        MarketDataPeriodType.MONTHLY,
                        periodStart
                    )
                    .orElseGet(Supplier {
                        dataFileRepository.save<MarketDataFile>(
                            MarketDataFile(
                                marketSymbol,
                                MarketDataType.KLINES,
                                interval,
                                MarketDataPeriodType.MONTHLY,
                                periodStart,
                                urlBuilder.buildMonthlyKlineZipUrl(marketType, symbol, interval, request.targetMonth)
                            )
                        )
                    })
            )
        }

        val existingTask = taskRepository.findByMarketSymbolIdAndTargetMonth(marketSymbol.id, periodStart)
        val sourceComplete = files.size == BinanceJobProperties.TARGET_INTERVALS.size
        val allImported = sourceComplete && files.stream()
            .allMatch { file: MarketDataFile -> file.status == MarketDataFileStatus.IMPORTED }
        if (existingTask.isEmpty() && allImported) {
            return HistoricalMonthRecoveryTaskRegistration(null, false, false)
        }

        var task = existingTask.orElseGet(Supplier {
            HistoricalMonthRecoveryTask(
                marketSymbol,
                request.targetMonth,
                BinanceJobProperties.TARGET_INTERVALS.size
            )
        })
        task.refreshSourceManifest(files.size)
        task = taskRepository.save<HistoricalMonthRecoveryTask>(task)
        return HistoricalMonthRecoveryTaskRegistration(
            task.id,
            existingTask.isEmpty(),
            !sourceComplete
        )
    }
}
