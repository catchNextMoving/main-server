package wcwdfu.weasel.tradingjournal.api

import java.util.UUID

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.*

class TradingJournalResponses private constructor() {
    @kotlin.jvm.JvmRecord
    data class Connection(
        val exchange: String?,
        val marketType: String?,
        val apiKeyFingerprint: String?,
        val status: String?,
        val lastSyncedAt: Instant?,
        val connectedAt: Instant?,
        val activeSyncId: UUID?,
        val resumableSyncId: UUID?,
        val journalTier: String?,
        val limits: JournalLimits?,
        val lastSyncId: UUID?,
        val historyBackfill: HistoryBackfill?,
        val storedFills: Long,
        val storedFinancialEvents: Long
    )

    @kotlin.jvm.JvmRecord
    data class JournalLimits(val historyYears: Int, val maxFills: Int, val maxLedgerEvents: Int)

    @kotlin.jvm.JvmRecord
    data class HistoryBackfill(val syncId: UUID?, val status: String?, val remainingWindows: Int, val retryAt: Instant?)

    @kotlin.jvm.JvmRecord
    data class Sync(
        val syncId: UUID?, val type: String?, val status: String?, val from: Instant?, val to: Instant?,
        val importedFills: Int, val importedLedgerEvents: Int, val importedDeposits: Int, val importedWithdrawals: Int,
        val errorCode: String?, val enabledPermissions: MutableList<String>?,
        val completedWindows: Int, val totalWindows: Int, val windows: MutableList<SyncWindow>?,
        val createdAt: Instant?, val startedAt: Instant?, val completedAt: Instant?, val retryAt: Instant?,
        val storedFills: Long, val storedFinancialEvents: Long
    )

    @kotlin.jvm.JvmRecord
    data class SyncWindow(
        val kind: String?,
        val from: Instant?,
        val to: Instant?,
        val status: String?,
        val attemptCount: Int,
        val errorCode: String?
    )

    interface EpisodeCollection { val items: MutableList<Episode>? }

    @kotlin.jvm.JvmRecord
    data class EpisodeList(override val items: MutableList<Episode>?, val nextCursor: String?, val hasMore: Boolean) :
        EpisodeCollection

    @kotlin.jvm.JvmRecord
    data class EpisodePage(
        override val items: MutableList<Episode>?, val page: Int, val size: Int, val totalItems: Long, val totalPages: Long,
        val hasPrevious: Boolean, val hasNext: Boolean
    ) : EpisodeCollection

    interface LedgerCollection { val items: MutableList<LedgerEvent>? }

    @kotlin.jvm.JvmRecord
    data class LedgerList(override val items: MutableList<LedgerEvent>?, val nextCursor: String?, val hasMore: Boolean) :
        LedgerCollection

    @kotlin.jvm.JvmRecord
    data class LedgerPage(
        override val items: MutableList<LedgerEvent>?, val page: Int, val size: Int, val totalItems: Long, val totalPages: Long,
        val hasPrevious: Boolean, val hasNext: Boolean
    ) : LedgerCollection

    @kotlin.jvm.JvmRecord
    data class LedgerEvent(
        val id: Long,
        val transactionId: Long,
        val eventType: String?,
        val incomeType: String?,
        val asset: String?,
        val symbol: String?,
        val amount: BigDecimal?,
        val occurredAtEpochMs: Long,
        val occurredAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    data class WalletTransactionPage(
        val items: MutableList<WalletTransaction>?,
        val page: Int,
        val size: Int,
        val totalItems: Long,
        val totalPages: Long,
        val hasPrevious: Boolean,
        val hasNext: Boolean
    )

    @kotlin.jvm.JvmRecord
    data class WalletTransaction(
        val id: Long,
        val direction: String?,
        val recordId: String?,
        val asset: String?,
        val amount: BigDecimal?,
        val withdrawalFee: BigDecimal?,
        val network: String?,
        val statusOriginal: String?,
        val statusNormalized: String?,
        val txId: String?,
        val occurredAt: Instant?,
        val completedAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    data class Episode(
        val id: Long,
        val symbol: String?,
        val marketType: String?,
        val positionSide: String?,
        val direction: String?,
        val status: String?,
        val openedAt: Instant?,
        val closedAt: Instant?,
        val entryQuantity: BigDecimal?,
        val exitQuantity: BigDecimal?,
        val averageEntryPrice: BigDecimal?,
        val averageExitPrice: BigDecimal?,
        val fillCount: Int,
        val realizedPnl: BigDecimal?,
        val commission: BigDecimal?,
        val fundingFee: BigDecimal?,
        val netPnl: BigDecimal?,
        val pnlAsset: String?,
        val commissionByAsset: MutableMap<String, String>?,
        val financialsComplete: Boolean,
        val fundingAllocationStatus: String?,
        val outcome: String?,
        val memo: String?,
        val important: Boolean,
        val hidden: Boolean,
        val entryNotional: BigDecimal?,
        val leverage: Int?,
        val entryInitialMargin: BigDecimal?,
        val preview: EpisodePreview?
    ) {
        @kotlin.jvm.JvmOverloads
        constructor(
            id: Long,
            symbol: String?,
            positionSide: String?,
            direction: String?,
            status: String?,
            openedAt: Instant?,
            closedAt: Instant?,
            entryQuantity: BigDecimal?,
            exitQuantity: BigDecimal?,
            averageEntryPrice: BigDecimal?,
            averageExitPrice: BigDecimal?,
            fillCount: Int,
            realizedPnl: BigDecimal?,
            commission: BigDecimal?,
            fundingFee: BigDecimal?,
            netPnl: BigDecimal?,
            pnlAsset: String?,
            commissionByAsset: MutableMap<String, String>?,
            financialsComplete: Boolean,
            fundingAllocationStatus: String?,
            outcome: String?,
            memo: String?,
            important: Boolean = false,
            hidden: Boolean = false
        ) : this(
            id, symbol, "USD_M_FUTURES", positionSide, direction, status, openedAt, closedAt, entryQuantity,
            exitQuantity, averageEntryPrice, averageExitPrice, fillCount, realizedPnl, commission,
            fundingFee, netPnl, pnlAsset, commissionByAsset, financialsComplete,
            fundingAllocationStatus, outcome, memo, important, hidden,
            if (entryQuantity == null || averageEntryPrice == null)
                null
            else
                entryQuantity.multiply(averageEntryPrice), null, null, null
        )
    }

    @kotlin.jvm.JvmRecord
    data class EpisodePreview(
        val timeframe: String?,
        val candles: MutableList<Candle>?,
        val entryMarker: FillMarker?,
        val exitMarker: FillMarker?
    )

    @kotlin.jvm.JvmRecord
    data class EpisodeState(
        val episodeId: Long, val important: Boolean, val hidden: Boolean, val importantUsage: ImportantUsage?
    )

    @kotlin.jvm.JvmRecord
    data class ImportantUsage(val current: Long, val limit: Int?, val unlimited: Boolean)

    @kotlin.jvm.JvmRecord
    data class HiddenEpisodeCounts(val groupTimeZone: String?, val counts: MutableList<HiddenEpisodeCount>?)

    @kotlin.jvm.JvmRecord
    data class HiddenEpisodeCount(val date: LocalDate?, val count: Long)

    @kotlin.jvm.JvmRecord
    data class EpisodeCalendar(val year: Int, val groupTimeZone: String?, val days: MutableList<EpisodeCalendarDay>?)

    @kotlin.jvm.JvmRecord
    data class EpisodeCalendarDay(
        val date: LocalDate?, val fromEpochMs: Long?, val toEpochMs: Long?, val episodeCount: Long,
        val netPnlByAsset: MutableMap<String, BigDecimal>?
    )

    @kotlin.jvm.JvmRecord
    data class EpisodeDetail(
        val episode: Episode?,
        val events: MutableList<Event>?,
        val actions: MutableList<PresentationAction>?
    )

    @kotlin.jvm.JvmRecord
    data class Event(
        val sequence: Int,
        val type: String?,
        val allocatedQuantity: BigDecimal?,
        val positionQuantityAfter: BigDecimal?,
        val allocatedRealizedPnl: BigDecimal?,
        val allocatedCommission: BigDecimal?,
        val fill: Fill?,
        val charts: MutableMap<String, Chart>?
    )

    @kotlin.jvm.JvmRecord
    data class Fill(
        val id: Long, val tradeId: Long, val orderId: Long, val executedAtEpochMs: Long, val executedAt: Instant?,
        val side: String?, val positionSide: String?, val price: BigDecimal?, val quantity: BigDecimal?,
        val quoteQuantity: BigDecimal?, val commission: BigDecimal?, val commissionAsset: String?,
        val realizedPnl: BigDecimal?, val maker: Boolean
    )

    @kotlin.jvm.JvmRecord
    data class Chart(
        val timeframe: String?,
        val marker: FillMarker?,
        val candles: MutableList<Candle>?,
        val continuationStartIndex: Int,
        val finalExitMarker: FillMarker?,
        val continuationStatus: ChartContinuationStatus?
    )

    enum class ChartContinuationStatus {
        NONE,
        FINAL_EXIT_INCLUDED,
        CAPPED_120,
        OPEN_POSITION_120
    }

    @kotlin.jvm.JvmRecord
    data class FillMarker(val executedAtEpochMs: Long, val price: BigDecimal?)

    @kotlin.jvm.JvmRecord
    data class PresentationAction(
        val id: String?,
        val sequence: Int,
        val type: String?,
        val orderId: Long,
        val fillCount: Int,
        val totalAllocatedQuantity: BigDecimal?,
        val weightedAveragePrice: BigDecimal?,
        val summedAllocatedRealizedPnl: BigDecimal?,
        val summedAllocatedCommission: BigDecimal?,
        val firstExecutedAtEpochMs: Long,
        val lastExecutedAtEpochMs: Long,
        val positionQuantityAfter: BigDecimal?,
        val aggregated: Boolean,
        val representativeEventSequence: Int,
        val charts: MutableMap<String, Chart>?
    )

    @kotlin.jvm.JvmRecord
    data class Candle(
        val openTimeEpochSeconds: Long, val closeTimeEpochSeconds: Long, val open: BigDecimal?, val high: BigDecimal?,
        val low: BigDecimal?, val close: BigDecimal?, val volume: BigDecimal?
    )

    @kotlin.jvm.JvmRecord
    data class Summary(
        val from: Instant?, val to: Instant?, val realizedPnl: BigDecimal?, val commission: BigDecimal?,
        val fundingFee: BigDecimal?, val deposits: BigDecimal?, val withdrawals: BigDecimal?,
        val netChange: BigDecimal?, val cumulative: MutableList<SummaryPoint>?, val tradeStatistics: TradeStatistics
    )

    data class TradeStatistics(val total: TradePerformance, val longTrades: TradePerformance, val shortTrades: TradePerformance)

    data class TradePerformance(
        val tradeCount: Long, val winningTradeCount: Long, val losingTradeCount: Long, val breakevenTradeCount: Long,
        val winRate: BigDecimal?, val incompleteFinancialTradeCount: Long
    )

    @kotlin.jvm.JvmRecord
    data class SummaryPoint(
        val time: Instant?,
        val realizedPnl: BigDecimal?,
        val commission: BigDecimal?,
        val fundingFee: BigDecimal?,
        val deposits: BigDecimal?,
        val withdrawals: BigDecimal?,
        val netChange: BigDecimal?,
        val cumulativeNetChange: BigDecimal?
    )

    @kotlin.jvm.JvmRecord
    data class SymbolSummary(val items: MutableList<SymbolProfitLoss>?)

    @kotlin.jvm.JvmRecord
    data class SymbolProfitLoss(
        val symbol: String?, val pnlAsset: String?, val closedEpisodeCount: Long, val grossProfit: BigDecimal?,
        val grossLoss: BigDecimal?, val netPnl: BigDecimal?, val incompleteFinancialEpisodeCount: Long
    )

    @kotlin.jvm.JvmRecord
    data class Error(val code: String?, val message: String?, val details: MutableMap<String, Any?>?)
}
