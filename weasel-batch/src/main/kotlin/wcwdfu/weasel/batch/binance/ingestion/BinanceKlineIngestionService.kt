package wcwdfu.weasel.batch.binance.ingestion

import kotlin.math.min
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceMarketSymbolResolver
import wcwdfu.weasel.batch.binance.infra.archive.BinancePublicDataUrlBuilder
import wcwdfu.weasel.batch.binance.infra.download.BinanceDownloadedFileCleanupService
import wcwdfu.weasel.batch.binance.infra.download.BinanceZipDownloader
import wcwdfu.weasel.batch.binance.ingestion.parsing.BinanceKlineZipParser
import wcwdfu.weasel.batch.binance.ingestion.persistence.BinanceKlineCandleWriter
import wcwdfu.weasel.batch.binance.ingestion.validation.BinanceKlineCandleValidator
import wcwdfu.weasel.batch.binance.ingestion.validation.BinanceKlineContinuityGap
import wcwdfu.weasel.batch.binance.ingestion.validation.BinanceKlineValidationResult
import wcwdfu.weasel.market.candle.domain.KlineInterval
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.datafile.domain.MarketDataType
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.function.Supplier

@Service
class BinanceKlineIngestionService(
    private val urlBuilder: BinancePublicDataUrlBuilder,
    private val downloader: BinanceZipDownloader,
    private val downloadedFileCleanupService: BinanceDownloadedFileCleanupService,
    private val parser: BinanceKlineZipParser,
    private val candleValidator: BinanceKlineCandleValidator,
    private val candleWriter: BinanceKlineCandleWriter,
    private val marketSymbolResolver: BinanceMarketSymbolResolver,
    private val intervalRepository: KlineIntervalRepository,
    private val dataFileRepository: MarketDataFileRepository,
    private val clock: Clock
) {

    fun ingest(request: BinanceKlineIngestionRequest): BinanceKlineIngestionResult {
        findInterval(request.interval!!)
        val marketSymbol = marketSymbolResolver.findOrCreate(request.marketType!!, request.symbol!!)
        val sourceUrl = urlBuilder.buildKlineZipUrl(request)
        val dataFile = dataFileRepository
            .findByMarketSymbolIdAndDataTypeAndIntervalAndPeriodTypeAndPeriodStart(
                marketSymbol.id,
                MarketDataType.KLINES,
                request.interval,
                request.periodType,
                request.periodStart
            )
            .orElseGet(Supplier {
                MarketDataFile(
                    marketSymbol,
                    MarketDataType.KLINES,
                    request.interval,
                    request.periodType,
                    request.periodStart,
                    sourceUrl
                )
            })

        return ingest(dataFile)
    }

    fun ingest(dataFile: MarketDataFile): BinanceKlineIngestionResult = ingest(dataFile, null, 0)

    fun ingest(
        dataFile: MarketDataFile,
        retryDelay: Duration?,
        maxAttempts: Int
    ): BinanceKlineIngestionResult {
        var dataFile = dataFile
        val request: BinanceKlineIngestionRequest = BinanceKlineIngestionRequest.Companion.from(dataFile)
        val interval = findInterval(request.interval!!)
        val sourceUrl = dataFile.sourceUrl
        log.debug("Starting Binance kline ingestion. sourceUrl={}", sourceUrl)

        try {
            dataFile = dataFileRepository.saveAndFlush<MarketDataFile>(dataFile)
            val downloadedFile = downloader.download(request, sourceUrl)
            dataFile.markDownloaded(
                downloadedFile.checksum,
                downloadedFile.checksumAlgorithm,
                downloadedFile.fileSizeBytes
            )
            dataFile.markImporting()
            dataFile = dataFileRepository.saveAndFlush<MarketDataFile>(dataFile)

            val parsedCandles = parser.parse(downloadedFile.path!!)
            val validationResult = candleValidator.validate(
                request,
                interval.durationMinutes!!,
                parsedCandles
            )
            val candles = validationResult.candles
            val warningMessage = warningMessage(validationResult)
            if (warningMessage != null) log.warn("{} sourceUrl={}", warningMessage, sourceUrl)
            val affectedRows = candleWriter.upsertAll(
                dataFile.marketSymbol!!.id,
                request.interval,
                dataFile.id,
                candles!!
            )
            val persistedRowCount = candleWriter.countBySourceFileId(
                dataFile.id, request.periodStartTime()!!, request.periodEndTime()!!
            )
            check(persistedRowCount == candles.size) {
                ("Persisted Binance candle count does not match the parsed file. parsed=" + candles.size
                        + ", persisted=" + persistedRowCount)
            }

            dataFile.markImported(
                parsedCandles.size,
                candles.size,
                validationResult.deduplicatedRowCount,
                warningMessage
            )
            dataFileRepository.save<MarketDataFile>(dataFile)
            downloadedFileCleanupService.deleteAfterCommit(downloadedFile)
            log.debug(
                "Completed Binance kline ingestion. sourceUrl={}, parsedRowCount={}, importedRowCount={}, affectedRowCount={}, deduplicatedRowCount={}",
                sourceUrl,
                parsedCandles.size,
                candles.size,
                affectedRows,
                validationResult.deduplicatedRowCount
            )
            return BinanceKlineIngestionResult(sourceUrl, parsedCandles.size, affectedRows)
        } catch (e: RuntimeException) {
            val nextAttemptAt = if (retryDelay != null && dataFile.attemptCount < maxAttempts)
                Instant.now(clock).plus(retryDelay)
            else
                null
            val errorMessage = if (e.message == null) e.javaClass.getSimpleName() else e.message
            dataFile.markFailed(errorMessage, nextAttemptAt)
            dataFileRepository.save<MarketDataFile>(dataFile)
            log.warn("Failed Binance kline ingestion. sourceUrl={}, error={}", sourceUrl, errorMessage, e)
            throw e
        }
    }

    private fun findInterval(interval: String): KlineInterval {
        val result = intervalRepository.findById(interval)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Unsupported kline interval: " + interval) })
        requireNotNull(result.durationMinutes) { "Calendar candles must be aggregated from stored 1d candles." }
        return result
    }

    private fun warningMessage(validationResult: BinanceKlineValidationResult): String? {
        val warnings: MutableList<String> = ArrayList<String>()
        if (validationResult.deduplicatedRowCount > 0) {
            val displayedOpenTimeCount: Int = min(10, validationResult.duplicateOpenTimes!!.size)
            val displayedOpenTimes: MutableList<Instant>? =
                validationResult.duplicateOpenTimes.subList(0, displayedOpenTimeCount)
            val omittedSuffix = if (validationResult.duplicateOpenTimes.size > displayedOpenTimeCount) ", ..." else ""
            warnings.add(
                ("Collapsed " + validationResult.deduplicatedRowCount
                        + " exact duplicate Binance kline row(s). duplicateOpenTimes=" + displayedOpenTimes + omittedSuffix)
            )
        }
        if (!validationResult.continuityGaps!!.isEmpty()) {
            val displayedGapCount: Int = min(10, validationResult.continuityGaps.size)
            val displayedGaps: MutableList<BinanceKlineContinuityGap>? = validationResult.continuityGaps
                .subList(0, displayedGapCount)
            val omittedSuffix = if (validationResult.continuityGaps.size > displayedGapCount) ", ..." else ""
            warnings.add(
                ("Accepted " + validationResult.continuityGaps.size
                        + " Binance source gap(s) containing " + validationResult.missingIntervalCount()
                        + " missing interval(s). gaps=" + displayedGaps + omittedSuffix)
            )
        }
        return if (warnings.isEmpty()) null else java.lang.String.join(" ", warnings)
    }

    companion object { private val log: Logger = LoggerFactory.getLogger(BinanceKlineIngestionService::class.java) }
}
