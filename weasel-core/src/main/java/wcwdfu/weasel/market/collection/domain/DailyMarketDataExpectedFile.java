package wcwdfu.weasel.market.collection.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;

@Entity
@Table(
    name = "daily_market_data_expected_file",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_daily_market_data_expected_file_target",
        columnNames = {"daily_run_id", "market_symbol_id", "interval_code"}
    )
)
public class DailyMarketDataExpectedFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "daily_run_id", nullable = false)
    private DailyMarketDataRun dailyRun;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "symbol_run_id", nullable = false)
    private DailyMarketDataSymbolRun symbolRun;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    private MarketSymbol marketSymbol;

    @Column(name = "interval_code", nullable = false, length = 10)
    private String interval;

    @Column(name = "source_url", nullable = false, columnDefinition = "text")
    private String sourceUrl;

    @Column(name = "checksum_url", nullable = false, columnDefinition = "text")
    private String checksumUrl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private DailyMarketDataExpectedFileStatus status;

    @Column(name = "checked_at")
    private Instant checkedAt;

    @Column(name = "check_error_message", columnDefinition = "text")
    private String checkErrorMessage;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "market_data_file_id")
    private MarketDataFile marketDataFile;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected DailyMarketDataExpectedFile() {
    }

    public DailyMarketDataExpectedFile(
        DailyMarketDataSymbolRun symbolRun,
        String interval,
        String sourceUrl
    ) {
        this.symbolRun = symbolRun;
        this.dailyRun = symbolRun.getDailyRun();
        this.marketSymbol = symbolRun.getMarketSymbol();
        this.interval = interval;
        this.sourceUrl = sourceUrl;
        this.checksumUrl = sourceUrl + ".CHECKSUM";
        this.status = DailyMarketDataExpectedFileStatus.PENDING;
    }

    public Long getId() {
        return id;
    }

    public DailyMarketDataRun getDailyRun() {
        return dailyRun;
    }

    public MarketSymbol getMarketSymbol() {
        return marketSymbol;
    }

    public DailyMarketDataSymbolRun getSymbolRun() {
        return symbolRun;
    }

    public String getInterval() {
        return interval;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public String getChecksumUrl() {
        return checksumUrl;
    }

    public DailyMarketDataExpectedFileStatus getStatus() {
        return status;
    }

    public Instant getCheckedAt() {
        return checkedAt;
    }

    public String getCheckErrorMessage() {
        return checkErrorMessage;
    }

    public MarketDataFile getMarketDataFile() {
        return marketDataFile;
    }

    public void linkMarketDataFile(MarketDataFile marketDataFile) {
        if (marketDataFile == null) {
            throw new IllegalArgumentException("marketDataFile must not be null.");
        }
        this.marketDataFile = marketDataFile;
    }

    public void recordAvailability(boolean zipAvailable, boolean checksumAvailable, Instant checkedAt) {
        this.checkedAt = checkedAt;
        checkErrorMessage = null;
        if (!zipAvailable) {
            status = DailyMarketDataExpectedFileStatus.MISSING_ZIP;
        } else if (!checksumAvailable) {
            status = DailyMarketDataExpectedFileStatus.MISSING_CHECKSUM;
        } else {
            status = DailyMarketDataExpectedFileStatus.READY;
        }
    }

    public void recordCheckError(String errorMessage, Instant checkedAt) {
        if (errorMessage == null || errorMessage.isBlank()) {
            throw new IllegalArgumentException("errorMessage must not be blank.");
        }
        this.checkedAt = checkedAt;
        this.checkErrorMessage = errorMessage;
        status = DailyMarketDataExpectedFileStatus.CHECK_ERROR;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
