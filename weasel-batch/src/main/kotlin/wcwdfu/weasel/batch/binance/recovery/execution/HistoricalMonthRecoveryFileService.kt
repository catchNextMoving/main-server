package wcwdfu.weasel.batch.binance.recovery.execution

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.datafile.domain.MarketDataType
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository
import java.time.Clock
import java.time.Instant
import java.util.function.Supplier

@Service
class HistoricalMonthRecoveryFileService(
    private val dataFileRepository: MarketDataFileRepository,
    private val clock: Clock
) {

    fun fileIds(target: HistoricalMonthRecoveryTarget): MutableList<Long> {
        return files(target).stream().map<Long> { obj: MarketDataFile -> obj.id }.toList()
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun claim(fileId: Long?, request: HistoricalMonthRecoveryRequest): MarketDataFile? {
        val dataFile = dataFileRepository.findByIdForUpdate(fileId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Market data file not found: " + fileId) })
        val now = Instant.now(clock)
        if (dataFile.status == MarketDataFileStatus.IMPORTED || dataFile.status == MarketDataFileStatus.SKIPPED || dataFile.attemptCount >= request.maxIngestionAttempts) return null
        if (dataFile.status == MarketDataFileStatus.IMPORTING && dataFile.leaseUntil != null && dataFile.leaseUntil!!
                .isAfter(now)
        ) return null
        dataFile.markClaimed(now, now.plus(request.ingestionLeaseDuration))
        return dataFileRepository.saveAndFlush<MarketDataFile>(dataFile)
    }

    fun summarize(target: HistoricalMonthRecoveryTarget): HistoricalMonthRecoveryFileSummary {
        val files = files(target)
        var importedFileCount = 0
        var failedFileCount = 0
        var sourceCandleRowCount: Long = 0
        for (file in files) {
            if (file.status == MarketDataFileStatus.IMPORTED) {
                importedFileCount++
                checkNotNull(file.importedRowCount) { "Imported monthly file has no row count: " + file.id }
                sourceCandleRowCount += file.importedRowCount!!.toLong()
            } else if (file.status == MarketDataFileStatus.FAILED) {
                failedFileCount++
            }
        }
        return HistoricalMonthRecoveryFileSummary(
            BinanceJobProperties.TARGET_INTERVALS.size,
            importedFileCount,
            failedFileCount,
            sourceCandleRowCount
        )
    }

    private fun files(target: HistoricalMonthRecoveryTarget): MutableList<MarketDataFile> {
        return dataFileRepository
            .findAllByMarketSymbolIdAndDataTypeAndPeriodTypeAndPeriodStartAndIntervalInOrderByIdAsc(
                target.marketSymbolId,
                MarketDataType.KLINES,
                MarketDataPeriodType.MONTHLY,
                target.targetMonth!!.atDay(1),
                BinanceJobProperties.TARGET_INTERVALS
            )
    }
}
