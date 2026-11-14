package wcwdfu.weasel.batch.search.feature.generation

import kotlin.math.min
import java.util.ArrayList
import java.util.HashMap
import java.util.Objects
import java.util.concurrent.ExecutionException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit

import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Service
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationRequest
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult
import wcwdfu.weasel.market.collection.domain.FeatureStageDurations
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.LongAdder
import java.util.function.Function
import java.util.function.Supplier
import java.util.function.ToLongFunction

@Service
class ChartWindowFeatureGenerationService(
    private val jdbcTemplate: NamedParameterJdbcTemplate,
    private val calculator: ChartWindowFeatureCalculator,
    private val writer: ChartWindowFeatureWriter,
    private val writeCoordinator: ChartWindowFeatureWriteCoordinator
) {

    fun openBatchSession(): ChartWindowFeatureBatchSession? { return writeCoordinator.openBatchSession() }

    fun generateDeferred(
        request: ChartWindowFeatureGenerationRequest, batch: ChartWindowFeatureBatchSession?
    ): CompletableFuture<ChartWindowFeatureGenerationResult> {
        val startedAt = System.nanoTime()
        Objects.requireNonNull<ChartWindowFeatureBatchSession?>(batch, "Deferred generation requires a batch session")
        val symbols = findSymbols(request)
        if (symbols.isEmpty()) return CompletableFuture.completedFuture<ChartWindowFeatureGenerationResult?>(
            ChartWindowFeatureGenerationResult(0, 0, 0, 0)
        )
        require(symbols.size == 1) { "Deferred generation requires one daily symbol" }
        return generateMeasured(symbols.first(), request, batch, startedAt)
    }

    private fun generateMeasured(
        symbol: ChartWindowFeatureSymbol, request: ChartWindowFeatureGenerationRequest,
        batch: ChartWindowFeatureBatchSession?, startedAt: Long
    ): CompletableFuture<ChartWindowFeatureGenerationResult> {
        val preparation = PreparationTimer(startedAt)
        val writes = ArrayList<CompletableFuture<ChartWindowFeatureWriteResult>>()
        val result = generateSymbol(
            symbol,
            request,
            ToLongFunction { replacements: MutableList<ChartWindowFeatureReplacement>? ->
                writes.add(
                    preparation.excludingWrite<CompletableFuture<ChartWindowFeatureWriteResult>>(
                        Supplier {
                            if (batch == null)
                                CompletableFuture.completedFuture<ChartWindowFeatureWriteResult?>(
                                    writeCoordinator.replaceAllMeasured(
                                        replacements!!
                                    )
                                )
                            else
                                batch.submitMeasured(replacements!!)
                        })
                )
                0L
            })
        val preparationMs = TimeUnit.NANOSECONDS.toMillis(preparation.elapsedNanos())
        return CompletableFuture.allOf(*writes.toTypedArray())
            .thenApply<ChartWindowFeatureGenerationResult?>(
                Function { ignored: Void? ->
                    val completed = writes.stream()
                        .map<ChartWindowFeatureWriteResult> { obj: CompletableFuture<ChartWindowFeatureWriteResult> -> obj.join() }
                        .toList()
                    ChartWindowFeatureGenerationResult(
                        1, result.generatedWindowCount,
                        completed.stream().mapToLong(ChartWindowFeatureWriteResult::affectedRows).sum(),
                        result.skippedWindowCount, FeatureStageDurations(
                            preparationMs,
                            TimeUnit.NANOSECONDS.toMillis(
                                completed.stream().mapToLong(ChartWindowFeatureWriteResult::queueNanos).sum()
                            ),
                            TimeUnit.NANOSECONDS.toMillis(
                                completed.stream().mapToLong(ChartWindowFeatureWriteResult::writeNanos).sum()
                            )
                        )
                    )
                })
    }

    private class PreparationTimer(private var resumedAt: Long) {
        private var elapsed: Long = 0

        fun <T> excludingWrite(write: Supplier<T>): T {
            elapsed += System.nanoTime() - resumedAt
            try { return write.get() } finally {
                resumedAt = System.nanoTime()
            }
        }

        fun elapsedNanos(): Long { return elapsed + System.nanoTime() - resumedAt }
    }

    fun generate(request: ChartWindowFeatureGenerationRequest): ChartWindowFeatureGenerationResult? {
        val startedAt = System.nanoTime()
        val symbols = findSymbols(request)
        if (symbols.isEmpty()) return ChartWindowFeatureGenerationResult(0, 0L, 0L, 0L)
        if (symbols.size == 1) {
            val symbol = symbols.get(0)
            try { return generateMeasured(symbol, request, null, startedAt).join() } catch (exception: RuntimeException) {
                throw IllegalStateException(
                    "Failed to generate chart window features for symbol: " + symbol.symbol, exception
                )
            }
        }

        val generatedWindowCount = LongAdder()
        val affectedRowCount = LongAdder()
        val skippedWindowCount = LongAdder()
        val workerCount: Int = min(request.workerCount, symbols.size)
        val executor = newExecutor(workerCount)
        val nextSymbolIndex = AtomicInteger()
        val futures: MutableList<Future<*>> = ArrayList<Future<*>>(workerCount)

        try {
            for (workerIndex in 0..<workerCount) {
                futures.add(executor.submit(Runnable {
                    while (true) {
                        val symbolIndex = nextSymbolIndex.getAndIncrement()
                        if (symbolIndex >= symbols.size) return@Runnable
                        val symbol = symbols.get(symbolIndex)
                        try {
                            val result = generateSymbol(symbol, request)
                            generatedWindowCount.add(result.generatedWindowCount)
                            affectedRowCount.add(result.affectedRowCount)
                            skippedWindowCount.add(result.skippedWindowCount)
                        } catch (exception: RuntimeException) {
                            throw IllegalStateException(
                                "Failed to generate chart window features for symbol: " + symbol.symbol,
                                exception
                            )
                        }
                    }
                }))
            }
            waitFor(futures)
        } finally {
            shutdown(executor)
        }

        return ChartWindowFeatureGenerationResult(
            symbols.size,
            generatedWindowCount.sum(),
            affectedRowCount.sum(),
            skippedWindowCount.sum()
        )
    }

    private fun generateSymbol(
        symbol: ChartWindowFeatureSymbol,
        request: ChartWindowFeatureGenerationRequest,
        write: ToLongFunction<MutableList<ChartWindowFeatureReplacement>> = ToLongFunction { replacements: MutableList<ChartWindowFeatureReplacement>? ->
            writeCoordinator.replaceAll(
                replacements!!
            )
        }
    ): SymbolGenerationResult {
        var generatedWindowCount = 0L
        var affectedRowCount = 0L
        var skippedWindowCount = 0L
        val anchors: MutableMap<String, Instant?> = HashMap<String, Instant?>()
        for (interval in request.intervals!!) {
            if (supports(symbol, interval, request.windowSizes!!)) anchors.put(
                interval,
                findFirstCandleOpenTime(symbol.id, interval)
            )
        }
        // Keep historical requests bounded to one UTC month while grouping all daily writes for a symbol.
        for (targetRange in splitByUtcMonth(request.startTime!!, request.endTime!!)) {
            val replacements: MutableList<ChartWindowFeatureReplacement> = ArrayList<ChartWindowFeatureReplacement>()
            for (interval in request.intervals) {
                val anchorOpenTime = anchors.get(interval)
                if (anchorOpenTime == null) continue
                val readEnd = readEndTime(
                    interval, request.windowSizes!!, targetRange.endTime!!, request.endTime, request.includeTrailingOverlap
                )
                // The query bounds candle opens; a 3d/1w candle may close after that bound.
                val writeRange = if (request.includeTrailingOverlap)
                    targetRange.copy(requestEndTime = readEnd.plus(intervalDuration(interval)))
                else targetRange
                val candles = findCandles(
                    symbol.id,
                    interval,
                    readStartTime(interval, request.windowSizes, targetRange.startTime!!)!!,
                    readEnd
                )
                for (windowSize in request.windowSizes) {
                    if (!ChartWindowFeaturePolicy.supports(interval, windowSize)) continue
                    val windows = selectWindows(
                        interval,
                        windowSize,
                        candles,
                        anchorOpenTime,
                        targetRange.startTime,
                        targetRange.endTime,
                        targetRange.includeLeadingOverlap
                    )
                    val existing = writer.inspectRange(
                        windowSize,
                        symbol.id,
                        interval,
                        request.featureVersion,
                        writeRange,
                        windows.stream().map<ChartWindowFeatureKey>(CandidateWindow::key).toList()
                    )
                    if (existing.matches) {
                        skippedWindowCount += windows.size.toLong()
                        continue
                    }
                    val rows = windows.stream()
                        .map<ChartWindowFeatureRow> { window: CandidateWindow ->
                            calculator.calculate(
                                symbol, interval, windowSize, request.featureVersion,
                                candles.subList(window.startIndex, window.startIndex + windowSize)
                            )
                        }
                        .toList()
                    generatedWindowCount += rows.size.toLong()
                    replacements.add(
                        ChartWindowFeatureReplacement(
                            windowSize,
                            symbol.id,
                            interval,
                            request.featureVersion,
                            writeRange,
                            rows,
                            existing.empty
                        )
                    )
                }
            }
            affectedRowCount += write.applyAsLong(replacements)
        }
        return SymbolGenerationResult(generatedWindowCount, affectedRowCount, skippedWindowCount)
    }

    private fun newExecutor(workerCount: Int): ExecutorService {
        val threadNumber = AtomicInteger()
        val threadFactory = ThreadFactory { task: Runnable ->
            val thread = Thread(task)
            thread.setName("chart-window-feature-" + threadNumber.incrementAndGet())
            thread
        }
        return Executors.newFixedThreadPool(workerCount, threadFactory)
    }

    private fun waitFor(futures: MutableList<Future<*>>) {
        for (future in futures) {
            try { future.get() } catch (exception: InterruptedException) {
                cancel(futures)
                Thread.currentThread().interrupt()
                throw IllegalStateException("Interrupted while generating chart window features.", exception)
            } catch (exception: ExecutionException) {
                cancel(futures)
                val cause = exception.cause
                if (cause is RuntimeException) throw cause
                throw IllegalStateException("Failed to generate chart window features.", cause)
            }
        }
    }

    private fun cancel(futures: MutableList<Future<*>>) {
        for (future in futures) future.cancel(true)
    }

    private fun shutdown(executor: ExecutorService) {
        executor.shutdown()
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) executor.shutdownNow()
        } catch (exception: InterruptedException) {
            executor.shutdownNow()
            Thread.currentThread().interrupt()
        }
    }

    private fun findSymbols(request: ChartWindowFeatureGenerationRequest): MutableList<ChartWindowFeatureSymbol> {
        val parameters: MutableMap<String, Any?> = HashMap<String, Any?>()
        parameters.put("marketTypesEmpty", request.marketTypes!!.isEmpty())
        parameters.put(
            "marketTypes",
            nonEmpty(request.marketTypes.stream().map<String> { obj: MarketType -> obj.name }.toList())
        )
        parameters.put("symbolsEmpty", request.symbols!!.isEmpty())
        parameters.put("symbols", nonEmpty(request.symbols))
        parameters.put("quoteAssetsEmpty", request.quoteAssets!!.isEmpty())
        parameters.put("quoteAssets", nonEmpty(request.quoteAssets))

        return jdbcTemplate.query<ChartWindowFeatureSymbol>(
            """select
    id,
    exchange,
    market_type,
    symbol
from market_symbol
where exchange = 'BINANCE'
  and (status = 'TRADING' or :symbolsEmpty = false)
  and (:marketTypesEmpty = true or market_type in (:marketTypes))
  and (:symbolsEmpty = true or symbol in (:symbols))
  and (:quoteAssetsEmpty = true or quote_asset in (:quoteAssets))
order by market_type, symbol""", parameters, SymbolRowMapper()
        ).stream()
            .filter { symbol: ChartWindowFeatureSymbol ->
                request.intervals!!.stream()
                    .anyMatch { interval: String -> supports(symbol, interval, request.windowSizes!!) }
            }
            .toList()
    }

    private fun supports(symbol: ChartWindowFeatureSymbol, interval: String?, windowSizes: MutableList<Int>): Boolean {
        return ChartWindowFeaturePolicy.supportsSymbol(interval, symbol.marketType, symbol.symbol)
                && windowSizes.stream()
            .anyMatch { windowSize: Int -> ChartWindowFeaturePolicy.supports(interval, windowSize) }
    }

    private fun nonEmpty(values: MutableList<String>): MutableList<String> {
        if (values.isEmpty()) return mutableListOf<String>("__NO_FILTER__")
        return values
    }

    private fun findCandles(
        marketSymbolId: Long,
        interval: String,
        startTime: Instant,
        endTime: Instant
    ): MutableList<ChartWindowFeatureCandle> {
        val parameters = java.util.Map.of<String, Any?>(
            "marketSymbolId", marketSymbolId,
            "interval", interval,
            "startTime", Timestamp.from(startTime),
            "endTime", Timestamp.from(endTime)
        )
        return jdbcTemplate.query<ChartWindowFeatureCandle>(
            """select
    open_time,
    close_time,
    open_price,
    high_price,
    low_price,
    close_price,
    quote_asset_volume
from kline_candle
where market_symbol_id = :marketSymbolId
  and interval_code = :interval
  and is_complete = true
  and open_time >= :startTime
  and open_time < :endTime
order by open_time asc""", parameters, CandleRowMapper()
        )
    }

    private fun findFirstCandleOpenTime(marketSymbolId: Long, interval: String): Instant? {
        val parameters = java.util.Map.of<String, Any?>(
            "marketSymbolId", marketSymbolId,
            "interval", interval
        )
        val openTimes: MutableList<Instant> = jdbcTemplate.query<Instant>(
            """select open_time
from kline_candle
where market_symbol_id = :marketSymbolId
  and interval_code = :interval
  and is_complete = true
order by open_time asc
limit 1""",
            parameters,
            RowMapper { rs: ResultSet?, rowNum: Int -> rs!!.getTimestamp("open_time").toInstant() })
        if (openTimes.isEmpty()) return null
        return openTimes.get(0)
    }

    private fun selectWindows(
        interval: String,
        windowSize: Int,
        candles: MutableList<ChartWindowFeatureCandle>,
        anchorOpenTime: Instant,
        targetStartTime: Instant,
        targetEndTime: Instant,
        includeLeadingOverlap: Boolean
    ): MutableList<CandidateWindow> {
        if (candles.size < windowSize) return mutableListOf<CandidateWindow>()
        val stride = ChartWindowFeaturePolicy.stride(windowSize)
        val windows: MutableList<CandidateWindow> = ArrayList<CandidateWindow>()
        var start = 0
        while (start + windowSize <= candles.size) {
            if (!isStrideAligned(anchorOpenTime, candles.get(start).openTime, interval, stride)) {
                start++
                continue
            }
            val key = ChartWindowFeatureKey(
                candles.get(start).openTime, candles.get(start + windowSize - 1).closeTime
            )
            if (!belongsToTarget(key, targetStartTime, targetEndTime, includeLeadingOverlap)) {
                start++
                continue
            }
            val windowCandles = candles.subList(start, start + windowSize)
            if (!hasContinuousOpenTimes(windowCandles, interval)) {
                start++
                continue
            }
            windows.add(CandidateWindow(start, key))
            start++
        }
        return windows
    }

    private fun readStartTime(interval: String, windowSizes: MutableList<Int>, targetStartTime: Instant): Instant? {
        val maxWindowSize = ChartWindowFeaturePolicy.maxWindowSize(interval, windowSizes)
        // Daily boundaries need not align with a 3d/1w candle open; include the candle containing the start.
        return targetStartTime.minus(intervalDuration(interval).multipliedBy(maxWindowSize.toLong()))
    }

    private fun readEndTime(
        interval: String,
        windowSizes: MutableList<Int>,
        targetEndTime: Instant,
        requestEndTime: Instant,
        includeTrailingOverlap: Boolean
    ): Instant {
        val maxWindowSize = ChartWindowFeaturePolicy.maxWindowSize(interval, windowSizes)
        val expandedEndTime = targetEndTime.plus(
            intervalDuration(interval).multipliedBy(maxWindowSize - 1L)
        )
        return if (includeTrailingOverlap || expandedEndTime.isBefore(requestEndTime)) expandedEndTime else requestEndTime
    }

    private fun hasContinuousOpenTimes(candles: MutableList<ChartWindowFeatureCandle>, interval: String): Boolean {
        val expectedDuration = intervalDuration(interval)
        for (index in 1..<candles.size) {
            val actualDuration = Duration.between(
                candles.get(index - 1).openTime,
                candles.get(index).openTime
            )
            if (expectedDuration != actualDuration) return false
        }
        return true
    }

    private fun isStrideAligned(
        anchorOpenTime: Instant,
        windowStartTime: Instant?,
        interval: String,
        stride: Int
    ): Boolean {
        val offsetFromAnchor = Duration.between(anchorOpenTime, windowStartTime)
        if (offsetFromAnchor.isNegative()) return false
        val nanosFromAnchor = offsetFromAnchor.toNanos()
        val intervalNanos = intervalDuration(interval).toNanos()
        if (nanosFromAnchor % intervalNanos != 0L) return false
        return (nanosFromAnchor / intervalNanos) % stride == 0L
    }

    private fun belongsToTarget(
        row: ChartWindowFeatureKey,
        targetStartTime: Instant,
        targetEndTime: Instant,
        includeLeadingOverlap: Boolean
    ): Boolean {
        if (includeLeadingOverlap) {
            return row.windowEndTime!!.isAfter(targetStartTime) && row.windowStartTime!!.isBefore(targetEndTime)
        }
        return !row.windowStartTime!!.isBefore(targetStartTime) && row.windowStartTime.isBefore(targetEndTime)
    }

    private fun splitByUtcMonth(startTime: Instant, endTime: Instant): MutableList<ChartWindowFeatureTargetRange> {
        val ranges: MutableList<ChartWindowFeatureTargetRange> = ArrayList<ChartWindowFeatureTargetRange>()
        var rangeStart = startTime
        var includeLeadingOverlap = true
        while (rangeStart.isBefore(endTime)) {
            val utcStart = rangeStart.atZone(ZoneOffset.UTC)
            val nextMonthStart = utcStart
                .withDayOfMonth(1)
                .toLocalDate()
                .plusMonths(1)
                .atStartOfDay()
                .toInstant(ZoneOffset.UTC)
            val rangeEnd = if (nextMonthStart.isBefore(endTime)) nextMonthStart else endTime
            ranges.add(
                ChartWindowFeatureTargetRange(
                    rangeStart,
                    rangeEnd,
                    endTime,
                    includeLeadingOverlap
                )
            )
            rangeStart = rangeEnd
            includeLeadingOverlap = false
        }
        return ranges
    }

    private fun intervalDuration(interval: String): Duration {
        return ChartWindowFeaturePolicy.intervalDuration(interval)
    }

    @kotlin.jvm.JvmRecord
    private data class SymbolGenerationResult(
        val generatedWindowCount: Long,
        val affectedRowCount: Long,
        val skippedWindowCount: Long
    )

    @kotlin.jvm.JvmRecord
    private data class CandidateWindow(val startIndex: Int, val key: ChartWindowFeatureKey?)

    private class SymbolRowMapper : RowMapper<ChartWindowFeatureSymbol> {
        @kotlin.Throws(SQLException::class)
        override fun mapRow(rs: ResultSet, rowNum: Int): ChartWindowFeatureSymbol {
            return ChartWindowFeatureSymbol(
                rs.getLong("id"),
                rs.getString("exchange"),
                rs.getString("market_type"),
                rs.getString("symbol")
            )
        }
    }

    private class CandleRowMapper : RowMapper<ChartWindowFeatureCandle> {
        @kotlin.Throws(SQLException::class)
        override fun mapRow(rs: ResultSet, rowNum: Int): ChartWindowFeatureCandle {
            return ChartWindowFeatureCandle(
                rs.getTimestamp("open_time").toInstant(),
                rs.getTimestamp("close_time").toInstant(),
                rs.getBigDecimal("open_price"),
                rs.getBigDecimal("high_price"),
                rs.getBigDecimal("low_price"),
                rs.getBigDecimal("close_price"),
                rs.getBigDecimal("quote_asset_volume")
            )
        }
    }
}
