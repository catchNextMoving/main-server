package wcwdfu.weasel.market.collection.domain

import wcwdfu.weasel.common.text.isJavaBlank

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint

import jakarta.persistence.*
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import java.time.Instant

@Entity
@Table(
    name = "daily_market_data_expected_file",
    uniqueConstraints = [UniqueConstraint(
        name = "uk_daily_market_data_expected_file_target",
        columnNames = ["daily_run_id", "market_symbol_id", "interval_code"]
    )]
)
class DailyMarketDataExpectedFile {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "daily_run_id", nullable = false)
    var dailyRun: DailyMarketDataRun? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "symbol_run_id", nullable = false)
    var symbolRun: DailyMarketDataSymbolRun? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    var marketSymbol: MarketSymbol? = null
        protected set

    @Column(name = "interval_code", nullable = false, length = 10)
    var interval: String? = null
        protected set

    @Column(name = "source_url", nullable = false, columnDefinition = "text")
    var sourceUrl: String? = null
        protected set

    @Column(name = "checksum_url", nullable = false, columnDefinition = "text")
    var checksumUrl: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    var status: DailyMarketDataExpectedFileStatus? = null
        protected set

    @Column(name = "checked_at")
    var checkedAt: Instant? = null
        protected set

    @Column(name = "check_error_message", columnDefinition = "text")
    var checkErrorMessage: String? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "market_data_file_id")
    var marketDataFile: MarketDataFile? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    constructor(
        symbolRun: DailyMarketDataSymbolRun,
        interval: String?,
        sourceUrl: String?
    ) {
        this.symbolRun = symbolRun
        this.dailyRun = symbolRun.getDailyRun()
        this.marketSymbol = symbolRun.marketSymbol
        this.interval = interval
        this.sourceUrl = sourceUrl
        this.checksumUrl = sourceUrl + ".CHECKSUM"
        this.status = DailyMarketDataExpectedFileStatus.PENDING
    }

    fun linkMarketDataFile(marketDataFile: MarketDataFile) {
        requireNotNull(marketDataFile) { "marketDataFile must not be null." }
        this.marketDataFile = marketDataFile
    }

    fun recordAvailability(zipAvailable: Boolean, checksumAvailable: Boolean, checkedAt: Instant?) {
        this.checkedAt = checkedAt
        checkErrorMessage = null
        if (!zipAvailable) status = DailyMarketDataExpectedFileStatus.MISSING_ZIP else if (!checksumAvailable) {
            status = DailyMarketDataExpectedFileStatus.MISSING_CHECKSUM
        } else {
            status = DailyMarketDataExpectedFileStatus.READY
        }
    }

    fun recordCheckError(errorMessage: String, checkedAt: Instant?) {
        require(!(errorMessage == null || errorMessage.isJavaBlank())) { "errorMessage must not be blank." }
        this.checkedAt = checkedAt
        this.checkErrorMessage = errorMessage
        status = DailyMarketDataExpectedFileStatus.CHECK_ERROR
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        createdAt = now
        updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { updatedAt = Instant.now() }
}
