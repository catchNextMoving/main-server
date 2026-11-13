package wcwdfu.weasel.market.collection.domain

import wcwdfu.weasel.common.text.isJavaBlank

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table

import jakarta.persistence.*
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.*

@Entity
@Table(name = "daily_market_data_manual_request")
class DailyMarketDataManualRequest {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "period_type", nullable = false, length = 20)
    var periodType: DailyMarketDataManualRequestPeriodType? = null
        protected set

    @Column(name = "target_day")
    var targetDay: LocalDate? = null
        protected set

    @Column(name = "target_month")
    var targetMonth: LocalDate? = null
        protected set

    @Column(name = "market_types", nullable = false, length = 100)
    private var marketTypes: String? = null

    @Column(nullable = false, columnDefinition = "text")
    private var symbols: String? = null

    @Column(name = "source_intervals", nullable = false, length = 50)
    private var sourceIntervals: String? = null

    @Column(name = "quote_assets", nullable = false, length = 100)
    private var quoteAssets: String? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    var status: DailyMarketDataManualRequestStatus? = null
        protected set

    @Column(name = "requested_by_user_id", nullable = false)
    var requestedByUserId: Long? = null
        protected set

    @Column(name = "requested_by_email", nullable = false, length = 320)
    var requestedByEmail: String? = null
        protected set

    @Column(name = "request_reason", length = 500)
    var requestReason: String? = null
        protected set

    @Column(name = "launch_error_message", length = 2000)
    var launchErrorMessage: String? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        protected set

    @Column(name = "launch_requested_at")
    var launchRequestedAt: Instant? = null
        protected set

    @Column(name = "started_at")
    var startedAt: Instant? = null
        protected set

    @Column(name = "completed_at")
    var completedAt: Instant? = null
        protected set

    protected constructor()

    constructor(
        targetDay: LocalDate?,
        marketTypes: MutableList<String>,
        symbols: MutableList<String>,
        sourceIntervals: MutableList<String>,
        quoteAssets: MutableList<String>,
        requestedByUserId: Long?,
        requestedByEmail: String?,
        requestReason: String?,
        createdAt: Instant?
    ) : this(
        targetDay,
        marketTypes,
        DailyMarketDataManualSymbolSelectionMode.EXPLICIT,
        symbols,
        sourceIntervals,
        quoteAssets,
        requestedByUserId,
        requestedByEmail,
        requestReason,
        createdAt
    )

    constructor(
        targetDay: LocalDate?,
        marketTypes: MutableList<String>,
        symbolSelectionMode: DailyMarketDataManualSymbolSelectionMode?,
        symbols: MutableList<String>,
        sourceIntervals: MutableList<String>,
        quoteAssets: MutableList<String>,
        requestedByUserId: Long?,
        requestedByEmail: String?,
        requestReason: String?,
        createdAt: Instant?
    ) {
        this.periodType = DailyMarketDataManualRequestPeriodType.DAILY
        this.targetDay = targetDay
        this.marketTypes = csv(marketTypes)
        this.symbols = if (symbolSelectionMode == DailyMarketDataManualSymbolSelectionMode.ALL)
            DailyMarketDataManualSymbolSelectionMode.ALL.name
        else
            csv(symbols)
        this.sourceIntervals = csv(sourceIntervals)
        this.quoteAssets = csv(quoteAssets)
        this.status = DailyMarketDataManualRequestStatus.QUEUED
        this.requestedByUserId = requestedByUserId
        this.requestedByEmail = requestedByEmail
        this.requestReason = requestReason
        this.createdAt = createdAt
    }

    fun getMarketTypes(): MutableList<String> { return Companion.values(marketTypes!!) }

    val symbolSelectionMode: DailyMarketDataManualSymbolSelectionMode
        get() = if (DailyMarketDataManualSymbolSelectionMode.ALL.name == symbols)
            DailyMarketDataManualSymbolSelectionMode.ALL
        else
            DailyMarketDataManualSymbolSelectionMode.EXPLICIT

    fun getSymbols(): MutableList<String>? {
        return if (this.symbolSelectionMode == DailyMarketDataManualSymbolSelectionMode.ALL) mutableListOf<String>() else
            Companion.values(symbols!!)
    }

    fun getSourceIntervals(): MutableList<String> { return Companion.values(sourceIntervals!!) }

    fun getQuoteAssets(): MutableList<String> { return Companion.values(quoteAssets!!) }

    fun markLaunchRequested(at: Instant?) {
        status = DailyMarketDataManualRequestStatus.LAUNCH_REQUESTED
        launchRequestedAt = at
        launchErrorMessage = null
    }

    fun markQueued() {
        status = DailyMarketDataManualRequestStatus.QUEUED
        launchRequestedAt = null
        launchErrorMessage = null
    }

    fun markLaunchFailed(message: String?, at: Instant?) {
        status = DailyMarketDataManualRequestStatus.LAUNCH_FAILED
        launchRequestedAt = at
        launchErrorMessage = truncate(message, 2000)
    }

    fun markWaitingForLock() { status = DailyMarketDataManualRequestStatus.WAITING_FOR_LOCK }

    fun markRunning(at: Instant?) {
        status = DailyMarketDataManualRequestStatus.RUNNING
        if (startedAt == null) startedAt = at
        launchErrorMessage = null
    }

    fun complete(successful: Boolean, completedWithWarnings: Boolean, at: Instant?, errorMessage: String?) {
        status = if (!successful)
            DailyMarketDataManualRequestStatus.FAILED
        else
            if (completedWithWarnings)
                DailyMarketDataManualRequestStatus.COMPLETED_WITH_WARNINGS
            else
                DailyMarketDataManualRequestStatus.COMPLETED
        completedAt = at
        launchErrorMessage = if (successful) null else truncate(errorMessage, 2000)
    }

    companion object {
        fun monthly(
            targetMonth: YearMonth,
            marketTypes: MutableList<String>,
            symbolSelectionMode: DailyMarketDataManualSymbolSelectionMode?,
            symbols: MutableList<String>,
            requestedByUserId: Long?,
            requestedByEmail: String?,
            requestReason: String?,
            createdAt: Instant?
        ): DailyMarketDataManualRequest {
            val request = DailyMarketDataManualRequest(
                null,
                marketTypes,
                symbolSelectionMode,
                symbols,
                mutableListOf<String>("5m", "1h", "1d"),
                mutableListOf<String>("USDT"),
                requestedByUserId,
                requestedByEmail,
                requestReason,
                createdAt
            )
            request.periodType = DailyMarketDataManualRequestPeriodType.MONTHLY
            request.targetMonth = targetMonth.atDay(1)
            return request
        }

        private fun csv(values: MutableList<String>): String {
            require(!(values == null || values.isEmpty())) { "Manual request scope is empty." }
            return values.joinToString(",")
        }

        private fun values(csv: String): MutableList<String> {
            return csv.split(",").filter { it.isJavaBlank().not() }.toMutableList()
        }

        private fun truncate(value: String?, maxLength: Int): String? {
            if (value == null || value.length <= maxLength) return value
            return value.substring(0, maxLength)
        }
    }
}
