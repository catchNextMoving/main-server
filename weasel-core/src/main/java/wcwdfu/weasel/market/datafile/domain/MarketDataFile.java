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

    @Column(name = "discovered_at", nullable = false)
    private Instant discoveredAt;

    @Column(name = "downloaded_at")
    private Instant downloadedAt;

    @Column(name = "imported_at")
    private Instant importedAt;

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

    public void markDownloaded(String storagePath, String checksum, String checksumAlgorithm, long fileSizeBytes) {
        this.storagePath = storagePath;
        this.checksum = checksum;
        this.checksumAlgorithm = checksumAlgorithm;
        this.fileSizeBytes = fileSizeBytes;
        this.status = MarketDataFileStatus.DOWNLOADED;
        this.downloadedAt = Instant.now();
        this.errorMessage = null;
    }

    public void markImporting() {
        this.status = MarketDataFileStatus.IMPORTING;
        this.errorMessage = null;
    }

    public void markImported(int rowCount, int importedRowCount) {
        this.rowCount = rowCount;
        this.importedRowCount = importedRowCount;
        this.status = MarketDataFileStatus.IMPORTED;
        this.importedAt = Instant.now();
        this.errorMessage = null;
    }

    public void markFailed(String errorMessage) {
        this.status = MarketDataFileStatus.FAILED;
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
