package wcwdfu.weasel.batch.binance.importing.pending

import kotlin.math.min
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionService
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository

@Service
class BinancePendingIngestionService(
    private val fileClaimService: BinancePendingFileClaimService,
    private val intervalRepository: KlineIntervalRepository,
    private val ingestionService: BinanceKlineIngestionService
) {

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun ingest(request: BinancePendingIngestionRequest): BinancePendingIngestionResult {
        val intervals = resolveIntervals(request.intervals!!)

        var selectedFileCount = 0
        var importedFileCount = 0
        var failedFileCount = 0
        var parsedRowCount = 0
        var affectedRowCount = 0

        while (selectedFileCount < request.limit) {
            val claimLimit: Int = min(request.claimSize, request.limit - selectedFileCount)
            val pendingFiles = fileClaimService.claim(request, intervals!!, claimLimit)
            if (pendingFiles.isEmpty()) break

            selectedFileCount += pendingFiles.size
            for (dataFile in pendingFiles) {
                try {
                    val result = ingestionService.ingest(
                        dataFile,
                        request.retryDelay,
                        request.maxAttempts
                    )
                    importedFileCount++
                    parsedRowCount += result.parsedRowCount
                    affectedRowCount += result.affectedRowCount
                } catch (e: RuntimeException) {
                    failedFileCount++
                    log.warn(
                        "Failed pending Binance kline file ingestion. marketDataFileId={}, error={}",
                        dataFile.id,
                        e.message,
                        e
                    )
                }
            }
        }

        log.info(
            "Completed Binance pending ingestion. statuses={}, marketTypes={}, symbols={}, quoteAssets={}, intervals={}, periodType={}, startMonth={}, endMonth={}, startDay={}, endDay={}, limit={}, claimSize={}, selectedFileCount={}, importedFileCount={}, failedFileCount={}",
            request.statuses,
            request.marketTypes,
            request.symbols,
            request.quoteAssets,
            intervals,
            request.periodType(),
            request.startMonth(),
            request.endMonth(),
            request.startDay(),
            request.endDay(),
            request.limit,
            request.claimSize,
            selectedFileCount,
            importedFileCount,
            failedFileCount
        )
        return BinancePendingIngestionResult(
            selectedFileCount,
            importedFileCount,
            failedFileCount,
            parsedRowCount,
            affectedRowCount
        )
    }

    private fun resolveIntervals(intervals: MutableList<String>): MutableList<String>? {
        if (intervals.size == 1
            && BinanceJobProperties.TARGET_INTERVALS_TOKEN.equals(intervals.get(0), ignoreCase = true)
        ) { return BinanceJobProperties.TARGET_INTERVALS }
        for (interval in intervals) {
            require(intervalRepository.existsById(interval)) { "Unsupported kline interval: " + interval }
        }
        return intervals
    }

    companion object { private val log: Logger = LoggerFactory.getLogger(BinancePendingIngestionService::class.java) }
}
