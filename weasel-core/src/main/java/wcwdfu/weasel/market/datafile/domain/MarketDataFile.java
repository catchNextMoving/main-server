package wcwdfu.weasel.market.datafile.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.time.LocalDate;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Entity
@Table(
    name = "market_data_file",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_market_data_file_source",
            columnNames = {
                "exchange",
                "market_type",
                "data_type",
                "symbol",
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

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Exchange exchange;

    @Enumerated(EnumType.STRING)
    @Column(name = "market_type", nullable = false, length = 30)
    private MarketType marketType;

    @Enumerated(EnumType.STRING)
    @Column(name = "data_type", nullable = false, length = 30)
    private MarketDataType dataType;

    @Column(nullable = false, length = 40)
    private String symbol;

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
        Exchange exchange,
        MarketType marketType,
        MarketDataType dataType,
        String symbol,
        String interval,
        MarketDataPeriodType periodType,
        LocalDate periodStart,
        String sourceUrl
    ) {
        this.exchange = exchange;
        this.marketType = marketType;
        this.dataType = dataType;
        this.symbol = symbol;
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
