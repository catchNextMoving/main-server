package wcwdfu.weasel.tradingjournal.service

import wcwdfu.weasel.common.text.isJavaBlank

import java.time.Duration
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZoneId
import java.util.ArrayList
import java.util.Base64
import java.util.LinkedHashMap
import java.util.TreeMap
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator.ActionEvent
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ConnectionRecord
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DailyFinancialRecord
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.EpisodeRecord
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.EventRecord

import org.springframework.dao.EmptyResultDataAccessException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.tradingjournal.api.TradingJournalResponses
import wcwdfu.weasel.tradingjournal.api.TradingJournalResponses.*
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator.ActionDraft
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.*
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.time.*
import java.util.*
import java.util.function.Function
import java.util.function.Supplier
import java.util.stream.Collectors

@Service
@Transactional(readOnly = true)
class TradingJournalQueryService(
    private val repository: TradingJournalRepository,
    private val objectMapper: ObjectMapper,
    private val actionAggregator: PositionEpisodeActionAggregator,
    private val policyService: TradingJournalPolicyService,
    private val clock: Clock
) {
    fun connection(userAccountId: Long): TradingJournalResponses.Connection {
        val connection = repository.findConnection(userAccountId).orElseThrow<TradingJournalApiException>(Supplier {
            TradingJournalApiException(
                HttpStatus.NOT_FOUND, "TRADING_CONNECTION_NOT_FOUND",
                "Binance USD-M connection was not found."
            )
        })
        val policy = policyService.resolve(userAccountId)
        val storedCounts = repository.findStoredCounts(connection.id)
        return TradingJournalResponses.Connection(
            "BINANCE", "USD_M_FUTURES", connection.fingerprint, connection.status,
            connection.lastSyncedAt, connection.createdAt, repository.findActiveJobId(connection.id).orElse(null),
            repository.findWaitingFullJobId(connection.id).orElse(null),
            policy.tier!!.name, JournalLimits(
                policy.historyYears, policy.maxFills, policy.maxLedgerEvents
            ), repository.findLastForegroundJobId(connection.id).orElse(null),
            repository.findHistoryBackfill(connection.id)
                .map<HistoryBackfill>(Function { history: HistoryBackfillRecord ->
                    HistoryBackfill(
                        history.id, history.status, history.remainingWindows, history.retryAt
                    )
                }).orElse(null), storedCounts.fills, storedCounts.financialEvents
        )
    }

    fun job(userAccountId: Long, jobId: UUID?): TradingJournalResponses.Sync {
        val connection = requireConnectionForRead(userAccountId)
        val job = repository.findJob(connection.id, jobId).orElseThrow<TradingJournalApiException>(Supplier {
            TradingJournalApiException(
                HttpStatus.NOT_FOUND, "TRADING_SYNC_NOT_FOUND",
                "Trading journal sync was not found."
            )
        })
        val windows = repository.findDownloadWindows(jobId).stream()
            .map<SyncWindow> { window: DownloadWindowRecord ->
                SyncWindow(
                    window.kind,
                    window.from,
                    window.to,
                    window.status,
                    window.attemptCount,
                    window.errorCode
                )
            }.toList()
        val completedWindows = windows.stream()
            .filter { window: SyncWindow -> "IMPORTED" == window.status }
            .count().toInt()
        val storedCounts = repository.findStoredCounts(connection.id)
        return TradingJournalResponses.Sync(
            job.id, job.type, job.status, job.from, job.to, job.importedFills,
            job.importedLedgerEvents, job.importedDeposits, job.importedWithdrawals,
            job.errorCode, job.enabledPermissions, completedWindows, windows.size, windows,
            job.createdAt, job.startedAt, job.completedAt,
            if ("WAITING_RATE_LIMIT" == job.status)
                repository.findRateLimitRetryAt(jobId).orElse(null)
            else
                if ("WAITING_QUOTA" == job.status || "PARTIALLY_COMPLETED" == job.status)
                    repository.findArchiveRetryAt(jobId).orElse(null)
                else
                    null,
            storedCounts.fills, storedCounts.financialEvents
        )
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun episodes(
        userAccountId: Long,
        fromEpochMs: Long?,
        toEpochMs: Long?,
        requestedLimit: Int?,
        cursor: String?,
        requestedPage: Int?,
        requestedSize: Int?,
        symbol: String?,
        positionSide: String?,
        outcome: String?
    ): EpisodeCollection {
        return episodes(
            userAccountId, fromEpochMs, toEpochMs, requestedLimit, cursor, requestedPage, requestedSize,
            symbol, positionSide, outcome, null, null
        )
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun episodes(
        userAccountId: Long,
        fromEpochMs: Long?,
        toEpochMs: Long?,
        requestedLimit: Int?,
        cursor: String?,
        requestedPage: Int?,
        requestedSize: Int?,
        symbol: String?,
        positionSide: String?,
        outcome: String?,
        important: Boolean?,
        visibility: String?
    ): EpisodeCollection {
        return episodes(
            userAccountId, fromEpochMs, toEpochMs, requestedLimit, cursor, requestedPage, requestedSize,
            symbol, positionSide, outcome, important, visibility, false
        )
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun episodes(
        userAccountId: Long,
        fromEpochMs: Long?,
        toEpochMs: Long?,
        requestedLimit: Int?,
        cursor: String?,
        requestedPage: Int?,
        requestedSize: Int?,
        symbol: String?,
        positionSide: String?,
        outcome: String?,
        important: Boolean?,
        visibility: String?,
        includePreview: Boolean
    ): EpisodeCollection {
        val policy = policyService.resolve(userAccountId)
        val cutoff = policyService.cutoff(policy, clock.instant())
        val normalizedSymbol = normalizeOptional(symbol)
        val normalizedPositionSide =
            normalizeEnum(positionSide, mutableListOf<String>("BOTH", "LONG", "SHORT"), "positionSide")
        val normalizedOutcome = normalizeEnum(outcome, mutableListOf<String>("PROFIT", "LOSS", "BREAKEVEN"), "outcome")
        val normalizedVisibility = if (visibility == null || visibility.isJavaBlank())
            "VISIBLE"
        else
            normalizeEnum(visibility, mutableListOf<String>("VISIBLE", "HIDDEN", "ALL"), "visibility")
        if (requestedPage != null) {
            val pageRange = policyEpisodePageRange(
                validatePageMode(
                    fromEpochMs, toEpochMs, requestedLimit, cursor, requestedPage, requestedSize
                ), cutoff!!, policy, important
            )
            val connection = requireConnectionForRead(userAccountId)
            val size = if (requestedSize == null) DEFAULT_PAGE_SIZE else requestedSize
            val totalItems = repository.countEpisodes(
                connection.id, pageRange.from, pageRange.to,
                normalizedSymbol, normalizedPositionSide, normalizedOutcome, important, normalizedVisibility
            )
            val totalPages = totalPages(totalItems, size)
            val rows = if (requestedPage > totalPages) mutableListOf<EpisodeRecord>() else
                repository.findEpisodePage(
                    connection.id, pageRange.from, pageRange.to, normalizedSymbol,
                    normalizedPositionSide, normalizedOutcome, important, normalizedVisibility,
                    size, offset(requestedPage, size)
                )
            return EpisodePage(
                rows.stream().map<Episode> { row: EpisodeRecord -> episode(row, includePreview) }.toList(),
                requestedPage, size, totalItems, totalPages,
                requestedPage > 1 && totalPages > 0, requestedPage < totalPages
            )
        }
        if (requestedSize != null) invalid("size requires page.")
        val range = if (true == important)
            validateImportantRange(fromEpochMs, toEpochMs, cutoff!!, policy)
        else
            validateRange(fromEpochMs, toEpochMs, cutoff!!, policy)
        val connection = requireConnectionForRead(userAccountId)
        val from = range.from
        val to = range.to
        val limit = if (requestedLimit == null) DEFAULT_LIMIT else requestedLimit
        if (limit < 1 || limit > MAX_LIMIT) invalid("limit must be between 1 and 100.")
        val filterHash = filterHash(
            fromEpochMs, toEpochMs, normalizedSymbol, normalizedPositionSide, normalizedOutcome,
            important, normalizedVisibility
        )
        val decoded = if (cursor == null || cursor.isJavaBlank()) null else decodeCursor(cursor, filterHash)
        val snapshot = if (decoded == null) repository.maxEpisodeId(connection.id) else decoded.snapshotMaxId
        val rows = repository.findEpisodes(
            connection.id, snapshot, from, to,
            if (decoded == null) null else Instant.ofEpochMilli(decoded.openedAtEpochMs),
            if (decoded == null) null else decoded.episodeId,
            normalizedSymbol,
            normalizedPositionSide,
            normalizedOutcome,
            important,
            normalizedVisibility,
            limit + 1
        )
        val hasMore = rows.size > limit
        val page = if (hasMore) rows.subList(0, limit) else rows
        val next = if (hasMore) encodeCursor(
            Cursor(
                1, snapshot, page.last().openedAt!!.toEpochMilli(), page.last().id, filterHash
            )
        ) else null
        return EpisodeList(
            page.stream().map<Episode> { row: EpisodeRecord -> episode(row, includePreview) }.toList(),
            next,
            hasMore
        )
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun ledger(
        userAccountId: Long,
        fromEpochMs: Long?,
        toEpochMs: Long?,
        requestedLimit: Int?,
        cursor: String?,
        requestedPage: Int?,
        requestedSize: Int?,
        eventType: String?
    ): LedgerCollection {
        val policy = policyService.resolve(userAccountId)
        val cutoff = policyService.cutoff(policy, clock.instant())
        val normalizedType = normalizeEnum(
            eventType, mutableListOf<String>("FUNDING_FEE", "FUTURES_WALLET_TRANSFER", "OTHER"), "eventType"
        )
        if (requestedPage != null) {
            val pageRange = policyPageRange(
                validatePageMode(
                    fromEpochMs, toEpochMs, requestedLimit, cursor, requestedPage, requestedSize
                ), cutoff!!, policy
            )
            val connection = requireConnectionForRead(userAccountId)
            val size = if (requestedSize == null) DEFAULT_PAGE_SIZE else requestedSize
            val totalItems = repository.countLedgerEvents(
                connection.id, pageRange.from, pageRange.to, normalizedType
            )
            val totalPages = totalPages(totalItems, size)
            val rows = if (requestedPage > totalPages) mutableListOf<LedgerEventRecord>() else
                repository.findLedgerEventPage(
                    connection.id, pageRange.from, pageRange.to, normalizedType,
                    size, offset(requestedPage, size)
                )
            return LedgerPage(
                rows.stream().map<LedgerEvent> { event: LedgerEventRecord -> this.ledgerEvent(event) }.toList(),
                requestedPage,
                size,
                totalItems,
                totalPages,
                requestedPage > 1 && totalPages > 0,
                requestedPage < totalPages
            )
        }
        if (requestedSize != null) invalid("size requires page.")
        val range = validateRange(fromEpochMs, toEpochMs, cutoff!!, policy)
        val connection = requireConnectionForRead(userAccountId)
        val from = range.from
        val to = range.to
        val limit = if (requestedLimit == null) DEFAULT_LIMIT else requestedLimit
        if (limit < 1 || limit > MAX_LIMIT) invalid("limit must be between 1 and 100.")
        val filterHash = filterHash(fromEpochMs, toEpochMs, normalizedType)
        val decoded = if (cursor == null || cursor.isJavaBlank()) null else decodeCursor(cursor, filterHash)
        val snapshot = if (decoded == null) repository.maxLedgerEventId(connection.id) else decoded.snapshotMaxId
        val rows = repository.findLedgerEvents(
            connection.id, snapshot, from, to,
            if (decoded == null) null else Instant.ofEpochMilli(decoded.openedAtEpochMs),
            if (decoded == null) null else decoded.episodeId, normalizedType, limit + 1
        )
        val hasMore = rows.size > limit
        val page = if (hasMore) rows.subList(0, limit) else rows
        val next = if (hasMore) encodeCursor(
            Cursor(
                1, snapshot, page.last().occurredAt!!.toEpochMilli(), page.last().id, filterHash
            )
        ) else null
        return LedgerList(page.stream().map<LedgerEvent> { event: LedgerEventRecord -> this.ledgerEvent(event) }
            .toList(), next, hasMore)
    }

    @kotlin.jvm.JvmOverloads
    fun detail(userAccountId: Long, episodeId: Long, includeEventCharts: Boolean = true): EpisodeDetail {
        val connection = requireConnectionForRead(userAccountId)
        val policy = policyService.resolve(userAccountId)
        val cutoff = policyService.cutoff(policy, clock.instant())
        val episode =
            repository.findEpisode(connection.id, episodeId).orElseThrow<TradingJournalApiException>(Supplier {
                TradingJournalApiException(
                    HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                    "Trading episode was not found."
                )
            })
        if (episode.openedAt!!.isBefore(cutoff) && !episode.important) {
            throw TradingJournalApiException(
                HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                "Trading episode was not found."
            )
        }
        val eventRecords = repository.findEpisodeEvents(connection.id, episodeId)
        val events = eventRecords.stream()
            .map<TradingJournalResponses.Event> { event: EventRecord -> event(episode, event, includeEventCharts) }
            .toList()
        val eventRecordsBySequence = eventRecords.stream()
            .collect(Collectors.toMap(EventRecord::sequence, Function { event: EventRecord -> event }))
        val eventsBySequence = if (includeEventCharts)
            events.stream().collect(
                Collectors.toMap(
                    TradingJournalResponses.Event::sequence,
                    Function { event: TradingJournalResponses.Event? -> event })
            )
        else
            java.util.Map.of<Int, TradingJournalResponses.Event>()
        val actionDrafts = actionAggregator.aggregate(
            eventRecords.stream()
                .map<PositionEpisodeActionAggregator.ActionEvent> { event: EventRecord ->
                    PositionEpisodeActionAggregator.ActionEvent(
                        event.sequence, event.type, event.orderId, event.executedAtEpochMs, event.price,
                        event.allocatedQuantity, event.allocatedRealizedPnl, event.allocatedCommission,
                        event.positionQuantityAfter
                    )
                }
                .toList())
        val finalExitAction = actionDrafts.stream()
            .filter { action: ActionDraft -> "FINAL_EXIT" == action.type }
            .findFirst()
            .orElse(null)
        val actions = actionDrafts.stream()
            .map<PresentationAction> { action: ActionDraft ->
                var sourceCharts = java.util.Map.of<String, Chart>()
                if ("INITIAL_ENTRY" != action.type) {
                    sourceCharts = if (includeEventCharts)
                        eventsBySequence.get(action.representativeEventSequence)!!.charts
                    else
                        eventCharts(episode, eventRecordsBySequence.get(action.representativeEventSequence)!!)
                }
                PresentationAction(
                    actionId(episode.id, action),
                    action.sequence,
                    action.type,
                    action.orderId,
                    action.fillCount,
                    action.totalAllocatedQuantity,
                    action.weightedAveragePrice,
                    action.summedAllocatedRealizedPnl,
                    action.summedAllocatedCommission,
                    action.firstExecutedAtEpochMs,
                    action.lastExecutedAtEpochMs,
                    action.positionQuantityAfter,
                    action.aggregated,
                    action.representativeEventSequence,
                    actionCharts(episode, action, finalExitAction, sourceCharts)
                )
            }
            .toList()
        return EpisodeDetail(episode(episode), events, actions)
    }

    private fun actionId(episodeId: Long, action: ActionDraft): String {
        return episodeId.toString() + ":" + action.firstEventSequence + "-" + action.representativeEventSequence
    }

    private fun actionCharts(
        episode: EpisodeRecord,
        action: ActionDraft,
        finalExitAction: ActionDraft?,
        sourceCharts: MutableMap<String, Chart>
    ): MutableMap<String, Chart> {
        if ("INITIAL_ENTRY" == action.type) return initialEntryActionCharts(episode, action, finalExitAction)
        val charts: MutableMap<String, Chart> = LinkedHashMap<String, Chart>()
        val marker = FillMarker(
            action.lastExecutedAtEpochMs, action.weightedAveragePrice
        )
        sourceCharts.forEach { (timeframe: String?, chart: Chart?) ->
            charts.put(
                timeframe!!,
                Chart(
                    timeframe, marker, chart!!.candles, chart.candles!!.size, null,
                    ChartContinuationStatus.NONE
                )
            )
        }
        return charts
    }

    private fun initialEntryActionCharts(
        episode: EpisodeRecord,
        action: ActionDraft,
        finalExitAction: ActionDraft?
    ): MutableMap<String, Chart> {
        val charts: MutableMap<String, Chart> = LinkedHashMap<String, Chart>()
        val entryAt = Instant.ofEpochMilli(action.lastExecutedAtEpochMs)
        val finalExitAt = if (finalExitAction == null)
            episode.closedAt
        else
            Instant.ofEpochMilli(finalExitAction.lastExecutedAtEpochMs)
        val openPosition = episode.closedAt == null
        val entryMarker = FillMarker(
            action.lastExecutedAtEpochMs, action.weightedAveragePrice
        )
        for (timeframe in FULL_CHART_TIMEFRAMES) {
            val context = repository.findCandles(
                episode.marketSymbolId, timeframe, entryAt, CHART_CANDLE_LIMIT
            )
            val continuation = repository.findCandlesAfter(
                episode.marketSymbolId, timeframe, entryAt, finalExitAt, ENTRY_CONTINUATION_CANDLE_LIMIT
            )
            val candles: MutableList<Candle> = ArrayList<Candle>(context.size + continuation.size)
            context.stream().map<Candle> { candle: CandleRecord -> this.candle(candle) }
                .forEach { e: Candle -> candles.add(e) }
            val continuationStartIndex = candles.size
            continuation.stream().map<Candle> { candle: CandleRecord -> this.candle(candle) }
                .forEach { e: Candle -> candles.add(e) }
            val finalExitIncluded = !openPosition && finalExitAction != null && (context.stream()
                .anyMatch { candle: CandleRecord -> contains(candle, finalExitAt!!) }
                    || continuation.stream().anyMatch { candle: CandleRecord -> contains(candle, finalExitAt!!) })
            val finalExitMarker = if (finalExitIncluded)
                FillMarker(
                    finalExitAction.lastExecutedAtEpochMs, finalExitAction.weightedAveragePrice
                )
            else
                null
            val continuationStatus = if (openPosition)
                ChartContinuationStatus.OPEN_POSITION_120
            else
                if (finalExitIncluded)
                    ChartContinuationStatus.FINAL_EXIT_INCLUDED
                else
                    ChartContinuationStatus.CAPPED_120
            charts.put(
                timeframe, Chart(
                    timeframe, entryMarker, java.util.List.copyOf<Candle>(candles), continuationStartIndex,
                    finalExitMarker, continuationStatus
                )
            )
        }
        return charts
    }

    private fun contains(candle: CandleRecord, executedAt: Instant): Boolean {
        return !executedAt.isBefore(candle.openTime) && !executedAt.isAfter(candle.closeTime)
    }

    private fun candle(candle: CandleRecord): Candle {
        return Candle(
            candle.openTime!!.getEpochSecond(), candle.closeTime!!.getEpochSecond(), candle.open,
            candle.high, candle.low, candle.close, candle.volume
        )
    }

    @Transactional
    fun updateMemo(userAccountId: Long, episodeId: Long, memo: String?) {
        val connection = requireConnectionForRead(userAccountId)
        val policy = policyService.resolve(userAccountId)
        val cutoff = policyService.cutoff(policy, clock.instant())
        val episode =
            repository.findEpisode(connection.id, episodeId).orElseThrow<TradingJournalApiException>(Supplier {
                TradingJournalApiException(
                    HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                    "Trading episode was not found."
                )
            })
        if (episode.openedAt!!.isBefore(cutoff) && !episode.important) {
            throw TradingJournalApiException(
                HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                "Trading episode was not found."
            )
        }
        val normalized: String? = if (memo == null || memo.isJavaBlank()) null else memo.trim { it <= ' ' }
        if (normalized != null && normalized.length > 4000) invalid("memo must be at most 4000 characters.")
        try { repository.updateMemo(connection.id, episodeId, normalized) } catch (exception: EmptyResultDataAccessException) {
            throw TradingJournalApiException(
                HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                "Trading episode was not found."
            )
        }
    }

    @Transactional
    fun updateEpisodeState(
        userAccountId: Long,
        episodeId: Long,
        important: Boolean?,
        hidden: Boolean?
    ): EpisodeState {
        if (important == null && hidden == null) invalid("important or hidden must be provided.")
        val connection = requireConnectionForRead(userAccountId)
        val policy = policyService.resolve(userAccountId)
        repository.lockUserAccount(userAccountId)
        repository.lockConnection(connection.id)
        val episode =
            repository.findEpisode(connection.id, episodeId).orElseThrow<TradingJournalApiException>(Supplier {
                TradingJournalApiException(
                    HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                    "Trading episode was not found."
                )
            })
        val cutoff = policyService.cutoff(policy, clock.instant())
        if (episode.openedAt!!.isBefore(cutoff) && !episode.important && true == important) {
            throw TradingJournalApiException(
                HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                "Trading episode was not found."
            )
        }
        val current = repository.countImportantEpisodesForUser(userAccountId)
        try { repository.updateEpisodeState(connection.id, episodeId, important, hidden) } catch (exception: EmptyResultDataAccessException) {
            throw TradingJournalApiException(
                HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                "Trading episode was not found."
            )
        }
        val updatedImportant = if (important == null) episode.important else important
        val updatedHidden = if (hidden == null) episode.hidden else hidden
        val updatedCount = if (updatedImportant == episode.important)
            current
        else
            current + (if (updatedImportant) 1 else -1)
        return EpisodeState(
            episodeId,
            updatedImportant,
            updatedHidden,
            importantUsage(updatedCount)
        )
    }

    fun hiddenEpisodeCounts(
        userAccountId: Long,
        fromEpochMs: Long?,
        toEpochMs: Long?,
        symbol: String?,
        positionSide: String?,
        outcome: String?,
        important: Boolean?,
        groupTimeZone: String
    ): HiddenEpisodeCounts? {
        val policy = policyService.resolve(userAccountId)
        val cutoff = policyService.cutoff(policy, clock.instant())
        val range = optionalEpisodeRange(fromEpochMs, toEpochMs, cutoff!!, policy, important)
        val normalizedSymbol = normalizeOptional(symbol)
        val normalizedPositionSide =
            normalizeEnum(positionSide, mutableListOf<String>("BOTH", "LONG", "SHORT"), "positionSide")
        val normalizedOutcome = normalizeEnum(outcome, mutableListOf<String>("PROFIT", "LOSS", "BREAKEVEN"), "outcome")
        val normalizedTimeZone: String?
        try { normalizedTimeZone = ZoneId.of(groupTimeZone).getId() } catch (exception: RuntimeException) {
            invalid("groupTimeZone must be a valid IANA time zone.")
            return null
        }
        val connection = requireConnectionForRead(userAccountId)
        val counts = repository.countHiddenEpisodesByDate(
            connection.id, range.from, range.to!!, normalizedSymbol, normalizedPositionSide,
            normalizedOutcome, important, normalizedTimeZone
        ).stream().map<HiddenEpisodeCount> { record: HiddenEpisodeCountRecord ->
            HiddenEpisodeCount(
                record.date, record.count
            )
        }.toList()
        return HiddenEpisodeCounts(normalizedTimeZone, counts)
    }

    fun episodeCalendar(
        userAccountId: Long,
        year: Int,
        symbol: String?,
        positionSide: String?,
        outcome: String?,
        important: Boolean?,
        visibility: String?,
        groupTimeZone: String
    ): EpisodeCalendar? {
        if (year < 1970 || year > 9998) invalid("year must be between 1970 and 9998.")
        val normalizedSymbol = normalizeOptional(symbol)
        val normalizedPositionSide =
            normalizeEnum(positionSide, mutableListOf<String>("BOTH", "LONG", "SHORT"), "positionSide")
        val normalizedOutcome = normalizeEnum(outcome, mutableListOf<String>("PROFIT", "LOSS", "BREAKEVEN"), "outcome")
        val normalizedVisibility = if (visibility == null || visibility.isJavaBlank())
            "VISIBLE"
        else
            normalizeEnum(visibility, mutableListOf<String>("VISIBLE", "HIDDEN", "ALL"), "visibility")
        val zone: ZoneId
        try { zone = ZoneId.of(groupTimeZone) } catch (exception: RuntimeException) {
            invalid("groupTimeZone must be a valid IANA time zone.")
            return null
        }
        val policy = policyService.resolve(userAccountId)
        val cutoff = policyService.cutoff(policy, clock.instant())
        val latest = clock.instant().plusMillis(1)
        val first = LocalDate.of(year, 1, 1)
        val afterLast = first.plusYears(1)
        val yearStart = first.atStartOfDay(zone).toInstant()
        val yearEnd = afterLast.atStartOfDay(zone).toInstant()
        val start = if (true == important || yearStart.isAfter(cutoff)) yearStart else cutoff
        val end = if (yearEnd.isBefore(latest)) yearEnd else latest
        val connection = requireConnectionForRead(userAccountId)
        val aggregates = if (!start!!.isBefore(end)) mutableListOf<EpisodeCalendarRecord>() else
            repository.episodeCalendar(
                connection.id, start, end, normalizedSymbol, normalizedPositionSide,
                normalizedOutcome, important, normalizedVisibility, zone.getId()
            )
        val counts: MutableMap<LocalDate, Long> = HashMap<LocalDate, Long>()
        val pnlByDate: MutableMap<LocalDate, MutableMap<String, BigDecimal>> =
            HashMap<LocalDate, MutableMap<String, BigDecimal>>()
        for (aggregate in aggregates) {
            counts.merge(aggregate.date!!, aggregate.count) { a: Long?, b: Long -> java.lang.Long.sum(a!!, b) }
            if (aggregate.pnlAsset != null) {
                pnlByDate.computeIfAbsent(aggregate.date) { ignored: LocalDate -> LinkedHashMap<kotlin.String, BigDecimal>() }
                    .merge(aggregate.pnlAsset, aggregate.netPnl!!) { obj: BigDecimal?, augend: BigDecimal ->
                        obj!!.add(
                            augend
                        )
                    }
            }
        }
        val days: MutableList<EpisodeCalendarDay> = ArrayList<EpisodeCalendarDay>(first.lengthOfYear())
        var date = first
        while (date.isBefore(afterLast)) {
            val dayStart = date.atStartOfDay(zone).toInstant()
            val dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant()
            val from = if (dayStart.isAfter(start)) dayStart else start
            val to = if (dayEnd.isBefore(end)) dayEnd else end
            val selectable = from!!.isBefore(to)
            days.add(
                EpisodeCalendarDay(
                    date,
                    if (selectable) from.toEpochMilli() else null,
                    if (selectable) to.toEpochMilli() else null,
                    counts.getOrDefault(date, 0L),
                    java.util.Map.copyOf<String, BigDecimal>(pnlByDate.getOrDefault(date, java.util.Map.of<String, BigDecimal>()))
                )
            )
            date = date.plusDays(1)
        }
        return EpisodeCalendar(year, zone.getId(), java.util.List.copyOf<EpisodeCalendarDay>(days))
    }

    private fun importantUsage(current: Long): ImportantUsage { return ImportantUsage(current, null, true) }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun summary(userAccountId: Long, fromEpochMs: Long?, toEpochMs: Long?): TradingJournalResponses.Summary {
        val policy = policyService.resolve(userAccountId)
        val now = clock.instant()
        val cutoff = policyService.cutoff(policy, now)
        if ((fromEpochMs == null) != (toEpochMs == null)) invalid("from and to must be provided together.")
        val range = if (fromEpochMs == null)
            QueryRange(cutoff, now)
        else
            validateRange(fromEpochMs, toEpochMs, cutoff!!, policy)
        val connection = requireConnectionForRead(userAccountId)
        val from = range.from
        val to = range.to
        val days: TreeMap<Instant, MutableDaily> = TreeMap<Instant, MutableDaily>()
        merge(days, repository.dailyTradeFinancials(connection.id, from!!, to!!))
        merge(days, repository.dailyFunding(connection.id, from, to))
        for (transfer in repository.dailyTransfers(connection.id, from, to)) {
            val day = days.computeIfAbsent(requireNotNull(transfer.day)) { ignored: Instant -> MutableDaily() }
            day.deposits = day.deposits.add(transfer.deposits)
            day.withdrawals = day.withdrawals.add(transfer.withdrawals)
        }
        var cumulative = BigDecimal.ZERO
        val points: MutableList<SummaryPoint> = ArrayList<SummaryPoint>()
        for (entry in days.entries) {
            val day = entry.value
            val deposits = day.deposits
            val withdrawals = day.withdrawals
            val net = day.realized.subtract(day.commission).add(day.funding)
                .add(deposits).subtract(withdrawals)
            cumulative = cumulative.add(net)
            points.add(
                SummaryPoint(
                    entry.key, day.realized, day.commission, day.funding, deposits, withdrawals, net, cumulative
                )
            )
        }
        val realized = sum(points) { requireNotNull(it.realizedPnl) }
        val commission = sum(points) { requireNotNull(it.commission) }
        val funding = sum(points) { requireNotNull(it.fundingFee) }
        val deposits = sum(points) { requireNotNull(it.deposits) }
        val withdrawals = sum(points) { requireNotNull(it.withdrawals) }
        val net = if (points.isEmpty()) BigDecimal.ZERO else points.last().cumulativeNetChange
        return TradingJournalResponses.Summary(
            from, to, realized, commission, funding, deposits, withdrawals, net, points,
            tradeStatistics(connection.id, from, to)
        )
    }

    private fun tradeStatistics(connectionId: Long, from: Instant, to: Instant): TradeStatistics {
        val rows = repository.findClosedTradeStatistics(connectionId, from, to).associateBy { it.direction }
        val longTrades = tradePerformance(rows["LONG"])
        val shortTrades = tradePerformance(rows["SHORT"])
        val total = tradePerformance(ClosedTradeStatisticsRecord(
            "TOTAL", longTrades.tradeCount + shortTrades.tradeCount,
            longTrades.winningTradeCount + shortTrades.winningTradeCount,
            longTrades.losingTradeCount + shortTrades.losingTradeCount,
            longTrades.breakevenTradeCount + shortTrades.breakevenTradeCount,
            longTrades.incompleteFinancialTradeCount + shortTrades.incompleteFinancialTradeCount
        ))
        return TradeStatistics(total, longTrades, shortTrades)
    }

    private fun tradePerformance(row: ClosedTradeStatisticsRecord?): TradePerformance {
        val count = row?.tradeCount ?: 0L
        val wins = row?.winningTradeCount ?: 0L
        val winRate = if (count == 0L) null else BigDecimal.valueOf(wins)
            .multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP)
        return TradePerformance(count, wins, row?.losingTradeCount ?: 0L, row?.breakevenTradeCount ?: 0L,
            winRate, row?.incompleteFinancialTradeCount ?: 0L)
    }

    fun symbolSummary(userAccountId: Long): SymbolSummary {
        val connection = requireConnectionForRead(userAccountId)
        return SymbolSummary(
            repository.findSymbolSummaries(connection.id).stream().map<SymbolProfitLoss> { row: SymbolSummaryRecord ->
                SymbolProfitLoss(
                    row.symbol, row.pnlAsset, row.closedEpisodeCount, row.grossProfit,
                    row.grossLoss, row.netPnl, row.incompleteFinancialEpisodeCount
                )
            }.toList()
        )
    }

    fun walletTransactions(
        userAccountId: Long,
        fromEpochMs: Long?,
        toEpochMs: Long?,
        page: Int,
        size: Int,
        direction: String?
    ): WalletTransactionPage {
        val policy = policyService.resolve(userAccountId)
        val cutoff = policyService.cutoff(policy, clock.instant())
        val range = policyPageRange(
            validatePageMode(fromEpochMs, toEpochMs, null, null, page, size), cutoff!!, policy
        )
        val normalizedDirection = normalizeEnum(
            direction, mutableListOf<String>("DEPOSIT", "WITHDRAWAL"), "direction"
        )
        val connection = requireConnectionForRead(userAccountId)
        val totalItems = repository.countWalletTransactions(
            connection.id, range.from, range.to!!, normalizedDirection
        )
        val totalPages = totalPages(totalItems, size)
        val rows = if (page > totalPages) mutableListOf<WalletTransactionRecord>() else
            repository.findWalletTransactionPage(
                connection.id, range.from, range.to, normalizedDirection, size, offset(page, size)
            )
        return WalletTransactionPage(
            rows.stream().map<WalletTransaction> { row: WalletTransactionRecord ->
                WalletTransaction(
                    row.id, row.direction, row.recordId, row.asset, row.amount, row.withdrawalFee,
                    row.network, row.statusOriginal, row.statusNormalized, row.txId,
                    row.occurredAt, row.completedAt
                )
            }.toList(),
            page, size, totalItems, totalPages, page > 1 && totalPages > 0, page < totalPages
        )
    }

    private fun event(
        episode: EpisodeRecord,
        event: EventRecord,
        includeCharts: Boolean
    ): TradingJournalResponses.Event {
        val charts = if (includeCharts) eventCharts(episode, event) else java.util.Map.of<String, Chart>()
        return TradingJournalResponses.Event(
            event.sequence, event.type, event.allocatedQuantity, event.positionQuantityAfter,
            event.allocatedRealizedPnl, event.allocatedCommission,
            Fill(
                event.fillId, event.tradeId, event.orderId, event.executedAtEpochMs, event.executedAt,
                event.side, event.positionSide, event.price, event.quantity, event.quoteQuantity,
                event.commission, event.commissionAsset, event.realizedPnl, event.maker
            ),
            charts
        )
    }

    private fun eventCharts(episode: EpisodeRecord, event: EventRecord): MutableMap<String, Chart> {
        val timeframes: MutableList<String> = if ("INITIAL_ENTRY" == event.type || "FINAL_EXIT" == event.type)
            FULL_CHART_TIMEFRAMES
        else mutableListOf<String>("5m")
        val charts: MutableMap<String, Chart> = LinkedHashMap<String, Chart>()
        for (timeframe in timeframes) {
            val candles = repository.findCandles(
                episode.marketSymbolId, timeframe, event.executedAt!!, CHART_CANDLE_LIMIT
            )
                .stream()
                .map<Candle> { candle: CandleRecord -> this.candle(candle) }.toList()
            charts.put(
                timeframe, Chart(
                    timeframe,
                    FillMarker(event.executedAtEpochMs, event.price),
                    candles,
                    candles.size,
                    null,
                    ChartContinuationStatus.NONE
                )
            )
        }
        return charts
    }

    private fun episode(episode: EpisodeRecord, includePreview: Boolean = false): Episode {
        val entryNotional = if (episode.entryQuantity == null || episode.averageEntryPrice == null)
            null
        else
            episode.entryQuantity.multiply(episode.averageEntryPrice)
        return Episode(
            episode.id, episode.symbol, "USD_M_FUTURES", episode.positionKey, episode.direction, episode.status,
            episode.openedAt, episode.closedAt, episode.entryQuantity, episode.exitQuantity,
            episode.averageEntryPrice, episode.averageExitPrice, episode.fillCount,
            episode.realizedPnl, episode.commission, episode.fundingFee, episode.netPnl,
            episode.pnlAsset, parseMap(episode.commissionByAsset), episode.financialsComplete,
            episode.fundingAllocationStatus, episode.outcome, if (episode.memo == null) "" else episode.memo,
            episode.important, episode.hidden, entryNotional, null, null,
            if (includePreview) preview(episode) else null
        )
    }

    private fun preview(episode: EpisodeRecord): EpisodePreview? {
        val end = episode.closedAt
        if (end == null) {
            val candles = repository.findCandles(
                episode.marketSymbolId, "5m", clock.instant(), PREVIEW_CANDLE_LIMIT
            )
            if (candles.isEmpty()) return null
            return EpisodePreview(
                "5m", candles.stream().map<Candle> { candle: CandleRecord -> this.candle(candle) }.toList(),
                if (candles.stream().anyMatch { candle: CandleRecord -> contains(candle, episode.openedAt!!) })
                    FillMarker(
                        episode.openedAt!!.toEpochMilli(), if (episode.initialEntryPrice == null)
                            episode.averageEntryPrice
                        else
                            episode.initialEntryPrice
                    )
                else
                    null,
                null
            )
        }
        for (timeframe in FULL_CHART_TIMEFRAMES) {
            if (Duration.between(episode.openedAt, end).compareTo(
                    previewCandleDuration(timeframe)!!.multipliedBy(PREVIEW_CANDLE_LIMIT.toLong())
                ) > 0
            ) continue
            val candles = repository.findCandles(
                episode.marketSymbolId, timeframe, end, PREVIEW_CANDLE_LIMIT
            )
            if (!coversPreviewWindow(candles, episode.openedAt!!, end, timeframe)) continue
            return EpisodePreview(
                timeframe, candles.stream().map<Candle> { candle: CandleRecord -> this.candle(candle) }.toList(),
                FillMarker(
                    episode.openedAt.toEpochMilli(), if (episode.initialEntryPrice == null)
                        episode.averageEntryPrice
                    else
                        episode.initialEntryPrice
                ),
                FillMarker(
                    end.toEpochMilli(), if (episode.finalExitPrice == null)
                        episode.averageExitPrice
                    else
                        episode.finalExitPrice
                )
            )
        }
        return null
    }

    private fun coversPreviewWindow(
        candles: MutableList<CandleRecord>, entry: Instant, exit: Instant, timeframe: String
    ): Boolean {
        var entryIndex = -1
        var exitIndex = -1
        for (index in candles.indices) {
            if (entryIndex < 0 && contains(candles.get(index), entry)) entryIndex = index
            if (contains(candles.get(index), exit)) exitIndex = index
        }
        if (entryIndex < 0 || exitIndex < entryIndex) return false
        val period = previewCandleDuration(timeframe)
        for (index in entryIndex + 1..exitIndex) {
            if (Duration.between(candles.get(index - 1).openTime, candles.get(index).openTime)
                != period
            ) return false
        }
        return true
    }

    private fun previewCandleDuration(timeframe: String): Duration? {
        return when (timeframe) {
            "5m" -> Duration.ofMinutes(5)
            "1h" -> Duration.ofHours(1)
            "4h" -> Duration.ofHours(4)
            "1d" -> Duration.ofDays(1)
            "1w" -> Duration.ofDays(7)
            else -> throw IllegalArgumentException("Unsupported preview timeframe: " + timeframe)
        }
    }

    private fun parseMap(json: String?): MutableMap<String, String>? {
        try {
            return objectMapper.readValue<MutableMap<String, String>?>(
                json,
                object : TypeReference<MutableMap<String, String>?>() {})
        } catch (exception: RuntimeException) {
            return java.util.Map.of<String, String>()
        }
    }

    private fun merge(days: TreeMap<Instant, MutableDaily>, records: MutableList<DailyFinancialRecord>) {
        for (record in records) {
            val day = days.computeIfAbsent(requireNotNull(record.day)) { ignored: Instant -> MutableDaily() }
            day.realized = day.realized.add(record.realizedPnl)
            day.commission = day.commission.add(record.commission)
            day.funding = day.funding.add(record.fundingFee)
        }
    }

    private fun sum(
        points: MutableList<SummaryPoint>,
        mapper: Function<SummaryPoint, BigDecimal>?
    ): BigDecimal? {
        return points.stream().map<BigDecimal>(mapper)
            .reduce(BigDecimal.ZERO) { obj: BigDecimal?, augend: BigDecimal -> obj!!.add(augend) }
    }

    private fun filterHash(vararg filters: Any?): String? {
        try {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(filters.contentToString().toByteArray(StandardCharsets.UTF_8))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        } catch (exception: NoSuchAlgorithmException) {
            throw IllegalStateException(exception)
        }
    }

    private fun normalizeOptional(value: String?): String? {
        return if (value == null || value.isJavaBlank()) null else value.trim { it <= ' ' }.uppercase()
    }

    private fun normalizeEnum(value: String?, allowed: MutableList<String>, parameter: String?): String? {
        val normalized = normalizeOptional(value)
        if (normalized != null && !allowed.contains(normalized)) invalid("Unsupported " + parameter + ".")
        return normalized
    }

    private fun validatePageMode(
        fromEpochMs: Long?,
        toEpochMs: Long?,
        requestedLimit: Int?,
        cursor: String?,
        page: Int,
        requestedSize: Int?
    ): QueryRange {
        if (requestedLimit != null || cursor != null) invalid("page mode cannot be combined with limit or cursor.")
        if (page < 1) invalid("page must be at least 1.")
        val size = if (requestedSize == null) DEFAULT_PAGE_SIZE else requestedSize
        if (size < 1 || size > MAX_LIMIT) invalid("size must be between 1 and 100.")
        if ((fromEpochMs == null) != (toEpochMs == null)) invalid("from and to must be provided together.")
        if (fromEpochMs == null) return QueryRange(null, null)
        val from = Instant.ofEpochMilli(fromEpochMs)
        val to = Instant.ofEpochMilli(toEpochMs!!)
        if (!from.isBefore(to)) invalid("from must be before to.")
        if (Duration.between(from, to).compareTo(Duration.ofHours(26)) > 0) {
            invalid("page date range must not exceed 26 hours.")
        }
        return QueryRange(from, to)
    }

    private fun totalPages(totalItems: Long, size: Int): Long {
        return totalItems / size + (if (totalItems % size == 0L) 0 else 1)
    }

    private fun offset(page: Int, size: Int): Long { return (page - 1).toLong() * size }

    private fun ledgerEvent(event: LedgerEventRecord): LedgerEvent {
        return LedgerEvent(
            event.id, event.transactionId, event.eventType, event.incomeType, event.asset,
            event.symbol, event.amount, event.occurredAtEpochMs, event.occurredAt
        )
    }

    private fun validateRange(
        fromEpochMs: Long?,
        toEpochMs: Long?,
        cutoff: Instant,
        policy: JournalPolicy
    ): QueryRange {
        if (fromEpochMs == null || toEpochMs == null) invalid("from and to are required.")
        val from = Instant.ofEpochMilli(fromEpochMs!!)
        val to = Instant.ofEpochMilli(toEpochMs!!)
        if (!from.isBefore(to)) invalid("from must be before to.")
        val maximumTo = from.atZone(ZoneOffset.UTC).plusYears(policy.historyYears.toLong()).toInstant()
        if (from.isBefore(cutoff) || to.isAfter(maximumTo)) policyRangeExceeded(policy, cutoff)
        return QueryRange(from, to)
    }

    private fun validateImportantRange(
        fromEpochMs: Long?,
        toEpochMs: Long?,
        cutoff: Instant,
        policy: JournalPolicy
    ): QueryRange {
        if (fromEpochMs == null || toEpochMs == null) invalid("from and to are required.")
        val from = Instant.ofEpochMilli(fromEpochMs!!)
        val to = Instant.ofEpochMilli(toEpochMs!!)
        if (!from.isBefore(to)) invalid("from must be before to.")
        val maximumTo = from.atZone(ZoneOffset.UTC).plusYears(policy.historyYears.toLong()).toInstant()
        if (to.isAfter(maximumTo)) policyRangeExceeded(policy, cutoff)
        return QueryRange(from, to)
    }

    private fun optionalEpisodeRange(
        fromEpochMs: Long?,
        toEpochMs: Long?,
        cutoff: Instant,
        policy: JournalPolicy,
        important: Boolean?
    ): QueryRange {
        if ((fromEpochMs == null) != (toEpochMs == null)) invalid("from and to must be provided together.")
        if (fromEpochMs == null) {
            return if (true == important)
                QueryRange(null, clock.instant().plusMillis(1))
            else
                QueryRange(cutoff, clock.instant().plusMillis(1))
        }
        return if (true == important)
            validateImportantRange(fromEpochMs, toEpochMs, cutoff, policy)
        else
            validateRange(fromEpochMs, toEpochMs, cutoff, policy)
    }

    private fun policyEpisodePageRange(
        requested: QueryRange, cutoff: Instant, policy: JournalPolicy, important: Boolean?
    ): QueryRange {
        if ((true != important) && requested.from != null && requested.from.isBefore(cutoff) && requested.to!!.isAfter(
                cutoff
            )
        ) { return QueryRange(cutoff, requested.to) }
        return policyPageRange(requested, cutoff, policy, important)
    }

    private fun policyPageRange(
        requested: QueryRange,
        cutoff: Instant,
        policy: JournalPolicy,
        important: Boolean? = false
    ): QueryRange {
        if (true == important) return requested
        if (requested.from == null) return QueryRange(cutoff, clock.instant().plusMillis(1))
        if (requested.from.isBefore(cutoff)) policyRangeExceeded(policy, cutoff)
        return requested
    }

    private fun policyRangeExceeded(policy: JournalPolicy, cutoff: Instant) {
        throw TradingJournalApiException(
            HttpStatus.BAD_REQUEST,
            "TRADING_JOURNAL_POLICY_RANGE_EXCEEDED",
            "Requested range exceeds the current trading journal policy.",
            java.util.Map.of<String, Any?>(
                "journalTier", policy.tier!!.name,
                "historyYears", policy.historyYears,
                "maxFills", policy.maxFills,
                "maxLedgerEvents", policy.maxLedgerEvents,
                "earliestAllowedAt", cutoff
            ),
            null
        )
    }

    private fun encodeCursor(cursor: Cursor): String? {
        val raw = (cursor.version.toString() + ":" + cursor.snapshotMaxId + ":" + cursor.openedAtEpochMs
                + ":" + cursor.episodeId + ":" + cursor.filterHash)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray(StandardCharsets.UTF_8))
    }

    private fun decodeCursor(cursor: String?, expectedFilterHash: String?): Cursor {
        try {
            val raw = String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8)
            val parts: Array<String?> = raw.split(":".toRegex(), limit = 5).toTypedArray()
            val decoded = Cursor(
                parts[0]!!.toInt(), parts[1]!!.toLong(), parts[2]!!.toLong(),
                parts[3]!!.toLong(), parts[4]
            )
            if (decoded.version != 1 || decoded.filterHash != expectedFilterHash) {
                invalid("cursor does not match the current filters.")
            }
            return decoded
        } catch (exception: RuntimeException) {
            if (exception is TradingJournalApiException) throw exception
            throw TradingJournalApiException(
                HttpStatus.BAD_REQUEST, "TRADING_INVALID_CURSOR",
                "Trading journal cursor is invalid."
            )
        }
    }

    private fun invalid(message: String?) {
        throw TradingJournalApiException(HttpStatus.BAD_REQUEST, "TRADING_INVALID_REQUEST", message)
    }

    private fun requireConnectionForRead(userAccountId: Long): ConnectionRecord {
        return repository.findConnection(userAccountId).orElseThrow<TradingJournalApiException>(Supplier {
            TradingJournalApiException(
                HttpStatus.NOT_FOUND, "TRADING_CONNECTION_NOT_FOUND",
                "Binance USD-M connection was not found."
            )
        })
    }

    @kotlin.jvm.JvmRecord
    private data class Cursor(
        val version: Int, val snapshotMaxId: Long, val openedAtEpochMs: Long, val episodeId: Long,
        val filterHash: String?
    )

    @kotlin.jvm.JvmRecord
    private data class QueryRange(val from: Instant?, val to: Instant?)

    private class MutableDaily {
        var realized: BigDecimal = BigDecimal.ZERO
        var commission: BigDecimal = BigDecimal.ZERO
        var funding: BigDecimal = BigDecimal.ZERO
        var deposits: BigDecimal = BigDecimal.ZERO
        var withdrawals: BigDecimal = BigDecimal.ZERO
    }

    companion object {
        private const val DEFAULT_LIMIT = 30
        private const val MAX_LIMIT = 100
        private const val DEFAULT_PAGE_SIZE = 10
        private const val CHART_CANDLE_LIMIT = 240
        private const val ENTRY_CONTINUATION_CANDLE_LIMIT = 120
        private const val PREVIEW_CANDLE_LIMIT = 120
        private val FULL_CHART_TIMEFRAMES: MutableList<String> = mutableListOf<String>("5m", "1h", "4h", "1d", "1w")
    }
}
