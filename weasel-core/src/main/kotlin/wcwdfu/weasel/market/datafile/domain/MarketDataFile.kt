package wcwdfu.weasel.market.datafile.domain

import wcwdfu.weasel.common.text.isJavaBlank

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.FetchType
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import jakarta.persistence.Version

import jakarta.persistence.*
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import java.time.Instant
import java.time.LocalDate

@Entity
@Table(
    name = "market_data_file", uniqueConstraints = [UniqueConstraint(
        name = "uk_market_data_file_source",
        columnNames = ["market_symbol_id", "data_type", "interval_code", "period_type", "period_start"
        ]
    )]
)
class MarketDataFile {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    var marketSymbol: MarketSymbol? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "data_type", nullable = false, length = 30)
    var dataType: MarketDataType? = null
        protected set

    @Column(name = "interval_code", nullable = false, length = 10)
    var interval: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "period_type", nullable = false, length = 10)
    var periodType: MarketDataPeriodType? = null
        protected set

    @Column(name = "period_start", nullable = false)
    var periodStart: LocalDate? = null
        protected set

    @Column(name = "source_url", nullable = false, columnDefinition = "text")
    var sourceUrl: String? = null
        protected set

    @Column(length = 128)
    var checksum: String? = null
        protected set

    @Column(name = "checksum_algorithm", length = 20)
    var checksumAlgorithm: String? = null
        protected set

    @Column(name = "file_size_bytes")
    var fileSizeBytes: Long? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    var status: MarketDataFileStatus? = null
        protected set

    @Column(name = "row_count")
    var rowCount: Int? = null
        protected set

    @Column(name = "imported_row_count")
    var importedRowCount: Int? = null
        protected set

    @Column(name = "error_message", columnDefinition = "text")
    var errorMessage: String? = null
        protected set

    @Column(name = "deduplicated_row_count", nullable = false)
    var deduplicatedRowCount: Int = 0
        protected set

    @Column(name = "ingestion_warning_message", columnDefinition = "text")
    var ingestionWarningMessage: String? = null
        protected set

    @Column(name = "discovered_at", nullable = false)
    var discoveredAt: Instant? = null
        protected set

    @Column(name = "downloaded_at")
    var downloadedAt: Instant? = null
        protected set

    @Column(name = "imported_at")
    var importedAt: Instant? = null
        protected set

    @Column(name = "claimed_at")
    var claimedAt: Instant? = null
        protected set

    @Column(name = "lease_until")
    var leaseUntil: Instant? = null
        protected set

    @Column(name = "next_attempt_at")
    var nextAttemptAt: Instant? = null
        protected set

    @Column(name = "attempt_count", nullable = false)
    var attemptCount: Int = 0
        protected set

    @Version
    @Column(nullable = false)
    private var version: Long = 0

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant? = null
        protected set

    protected constructor()

    constructor(
        marketSymbol: MarketSymbol?,
        dataType: MarketDataType?,
        interval: String?,
        periodType: MarketDataPeriodType?,
        periodStart: LocalDate?,
        sourceUrl: String?
    ) {
        this.marketSymbol = marketSymbol
        this.dataType = dataType
        this.interval = interval
        this.periodType = periodType
        this.periodStart = periodStart
        this.sourceUrl = sourceUrl
        this.status = MarketDataFileStatus.DISCOVERED
        this.discoveredAt = Instant.now()
    }

    fun markDownloaded(checksum: String?, checksumAlgorithm: String?, fileSizeBytes: Long) {
        this.checksum = checksum
        this.checksumAlgorithm = checksumAlgorithm
        this.fileSizeBytes = fileSizeBytes
        this.status = MarketDataFileStatus.DOWNLOADED
        this.downloadedAt = Instant.now()
        this.errorMessage = null
    }

    fun markClaimed(claimedAt: Instant, leaseUntil: Instant) {
        require(!(claimedAt == null || leaseUntil == null || !leaseUntil.isAfter(claimedAt))) { "leaseUntil must be later than claimedAt." }
        this.claimedAt = claimedAt
        this.leaseUntil = leaseUntil
        this.nextAttemptAt = null
        this.attemptCount++
        this.status = MarketDataFileStatus.IMPORTING
        this.errorMessage = null
    }

    fun markImporting() {
        this.status = MarketDataFileStatus.IMPORTING
        this.errorMessage = null
    }

    @kotlin.jvm.JvmOverloads
    fun markImported(
        rowCount: Int,
        importedRowCount: Int,
        deduplicatedRowCount: Int = 0,
        ingestionWarningMessage: String? = null
    ) {
        require(!(rowCount < 0 || importedRowCount < 0 || deduplicatedRowCount < 0)) { "Import row counts must not be negative." }
        require(importedRowCount + deduplicatedRowCount == rowCount) { "Imported and deduplicated row counts must match the source row count." }
        require(!(deduplicatedRowCount > 0 && ingestionWarningMessage == null)) { "Ingestion warning must exist when rows were deduplicated." }
        require(!(ingestionWarningMessage != null && ingestionWarningMessage.isJavaBlank())) { "Ingestion warning must not be blank." }
        this.rowCount = rowCount
        this.importedRowCount = importedRowCount
        this.deduplicatedRowCount = deduplicatedRowCount
        this.ingestionWarningMessage = ingestionWarningMessage
        this.status = MarketDataFileStatus.IMPORTED
        this.importedAt = Instant.now()
        this.leaseUntil = null
        this.nextAttemptAt = null
        this.errorMessage = null
    }

    @kotlin.jvm.JvmOverloads
    fun markFailed(errorMessage: String?, nextAttemptAt: Instant? = null) {
        this.status = MarketDataFileStatus.FAILED
        this.leaseUntil = null
        this.nextAttemptAt = nextAttemptAt
        this.errorMessage = errorMessage
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        this.createdAt = now
        this.updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { this.updatedAt = Instant.now() }
}
