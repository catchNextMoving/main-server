package wcwdfu.weasel.market.datafile.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;

@Entity
@Table(
    name = "market_data_file",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_market_data_file_source",
            columnNames = {
                "market_symbol_id",
                "data_type",
                "interval_code",
                "period_type",
                "period_start"
            }
        )
    }
)
public class MarketDataFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    private MarketSymbol marketSymbol;

    @Enumerated(EnumType.STRING)
    @Column(name = "data_type", nullable = false, length = 30)
    private MarketDataType dataType;

    @Column(name = "interval_code", nullable = false, length = 10)
    private String interval;

    @Enumerated(EnumType.STRING)
    @Column(name = "period_type", nullable = false, length = 10)
    private MarketDataPeriodType periodType;

    @Column(name = "period_start", nullable = false)
    private LocalDate periodStart;

    @Column(name = "source_url", nullable = false, columnDefinition = "text")
    private String sourceUrl;

    @Column(name = "storage_path", columnDefinition = "text")
    private String storagePath;

    @Column(length = 128)
    private String checksum;

    @Column(name = "checksum_algorithm", length = 20)
    private String checksumAlgorithm;

    @Column(name = "file_size_bytes")
    private Long fileSizeBytes;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private MarketDataFileStatus status;

    @Column(name = "row_count")
    private Integer rowCount;

    @Column(name = "imported_row_count")
    private Integer importedRowCount;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "deduplicated_row_count", nullable = false)
    private int deduplicatedRowCount;

    @Column(name = "ingestion_warning_message", columnDefinition = "text")
    private String ingestionWarningMessage;

    @Column(name = "discovered_at", nullable = false)
    private Instant discoveredAt;

    @Column(name = "downloaded_at")
    private Instant downloadedAt;

    @Column(name = "imported_at")
    private Instant importedAt;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "lease_until")
    private Instant leaseUntil;

    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected MarketDataFile() {
    }

    public MarketDataFile(
        MarketSymbol marketSymbol,
        MarketDataType dataType,
        String interval,
        MarketDataPeriodType periodType,
        LocalDate periodStart,
        String sourceUrl
    ) {
        this.marketSymbol = marketSymbol;
        this.dataType = dataType;
        this.interval = interval;
        this.periodType = periodType;
        this.periodStart = periodStart;
        this.sourceUrl = sourceUrl;
        this.status = MarketDataFileStatus.DISCOVERED;
        this.discoveredAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public MarketSymbol getMarketSymbol() {
        return marketSymbol;
    }

    public MarketDataType getDataType() {
        return dataType;
    }

    public String getInterval() {
        return interval;
    }

    public MarketDataPeriodType getPeriodType() {
        return periodType;
    }

    public LocalDate getPeriodStart() {
        return periodStart;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public MarketDataFileStatus getStatus() {
        return status;
    }

    public String getStoragePath() {
        return storagePath;
    }

    public String getChecksum() {
        return checksum;
    }

    public String getChecksumAlgorithm() {
        return checksumAlgorithm;
    }

    public Long getFileSizeBytes() {
        return fileSizeBytes;
    }

    public Instant getClaimedAt() {
        return claimedAt;
    }

    public Instant getLeaseUntil() {
        return leaseUntil;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public Integer getRowCount() {
        return rowCount;
    }

    public Integer getImportedRowCount() {
        return importedRowCount;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public int getDeduplicatedRowCount() {
        return deduplicatedRowCount;
    }

    public String getIngestionWarningMessage() {
        return ingestionWarningMessage;
    }

    public Instant getDiscoveredAt() {
        return discoveredAt;
    }

    public Instant getDownloadedAt() {
        return downloadedAt;
    }

    public Instant getImportedAt() {
        return importedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void markDownloaded(String storagePath, String checksum, String checksumAlgorithm, long fileSizeBytes) {
        this.storagePath = storagePath;
        this.checksum = checksum;
        this.checksumAlgorithm = checksumAlgorithm;
        this.fileSizeBytes = fileSizeBytes;
        this.status = MarketDataFileStatus.DOWNLOADED;
        this.downloadedAt = Instant.now();
        this.errorMessage = null;
    }

    public void markClaimed(Instant claimedAt, Instant leaseUntil) {
        if (claimedAt == null || leaseUntil == null || !leaseUntil.isAfter(claimedAt)) {
            throw new IllegalArgumentException("leaseUntil must be later than claimedAt.");
        }
        this.claimedAt = claimedAt;
        this.leaseUntil = leaseUntil;
        this.nextAttemptAt = null;
        this.attemptCount++;
        this.status = MarketDataFileStatus.IMPORTING;
        this.errorMessage = null;
    }

    public void markImporting() {
        this.status = MarketDataFileStatus.IMPORTING;
        this.errorMessage = null;
    }

    public void markImported(int rowCount, int importedRowCount) {
        markImported(rowCount, importedRowCount, 0, null);
    }

    public void markImported(
        int rowCount,
        int importedRowCount,
        int deduplicatedRowCount,
        String ingestionWarningMessage
    ) {
        if (rowCount < 0 || importedRowCount < 0 || deduplicatedRowCount < 0) {
            throw new IllegalArgumentException("Import row counts must not be negative.");
        }
        if (importedRowCount + deduplicatedRowCount != rowCount) {
            throw new IllegalArgumentException("Imported and deduplicated row counts must match the source row count.");
        }
        if ((deduplicatedRowCount == 0) != (ingestionWarningMessage == null)) {
            throw new IllegalArgumentException("Ingestion warning must exist exactly when rows were deduplicated.");
        }
        if (ingestionWarningMessage != null && ingestionWarningMessage.isBlank()) {
            throw new IllegalArgumentException("Ingestion warning must not be blank.");
        }
        this.rowCount = rowCount;
        this.importedRowCount = importedRowCount;
        this.deduplicatedRowCount = deduplicatedRowCount;
        this.ingestionWarningMessage = ingestionWarningMessage;
        this.status = MarketDataFileStatus.IMPORTED;
        this.importedAt = Instant.now();
        this.leaseUntil = null;
        this.nextAttemptAt = null;
        this.errorMessage = null;
    }

    public void markFailed(String errorMessage) {
        markFailed(errorMessage, null);
    }

    public void markFailed(String errorMessage, Instant nextAttemptAt) {
        this.status = MarketDataFileStatus.FAILED;
        this.leaseUntil = null;
        this.nextAttemptAt = nextAttemptAt;
        this.errorMessage = errorMessage;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
