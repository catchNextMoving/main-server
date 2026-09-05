package wcwdfu.weasel.market.collection.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;

@Entity
@Table(name = "daily_market_data_manual_request")
public class DailyMarketDataManualRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "period_type", nullable = false, length = 20)
    private DailyMarketDataManualRequestPeriodType periodType;

    @Column(name = "target_day")
    private LocalDate targetDay;

    @Column(name = "target_month")
    private LocalDate targetMonth;

    @Column(name = "market_types", nullable = false, length = 100)
    private String marketTypes;

    @Column(nullable = false, columnDefinition = "text")
    private String symbols;

    @Column(name = "source_intervals", nullable = false, length = 50)
    private String sourceIntervals;

    @Column(name = "quote_assets", nullable = false, length = 100)
    private String quoteAssets;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private DailyMarketDataManualRequestStatus status;

    @Column(name = "requested_by_user_id", nullable = false)
    private Long requestedByUserId;

    @Column(name = "requested_by_email", nullable = false, length = 320)
    private String requestedByEmail;

    @Column(name = "request_reason", length = 500)
    private String requestReason;

    @Column(name = "launch_error_message", length = 2000)
    private String launchErrorMessage;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "launch_requested_at")
    private Instant launchRequestedAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected DailyMarketDataManualRequest() {
    }

    public DailyMarketDataManualRequest(
        LocalDate targetDay,
        List<String> marketTypes,
        List<String> symbols,
        List<String> sourceIntervals,
        List<String> quoteAssets,
        Long requestedByUserId,
        String requestedByEmail,
        String requestReason,
        Instant createdAt
    ) {
        this(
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
        );
    }

    public DailyMarketDataManualRequest(
        LocalDate targetDay,
        List<String> marketTypes,
        DailyMarketDataManualSymbolSelectionMode symbolSelectionMode,
        List<String> symbols,
        List<String> sourceIntervals,
        List<String> quoteAssets,
        Long requestedByUserId,
        String requestedByEmail,
        String requestReason,
        Instant createdAt
    ) {
        this.periodType = DailyMarketDataManualRequestPeriodType.DAILY;
        this.targetDay = targetDay;
        this.marketTypes = csv(marketTypes);
        this.symbols = symbolSelectionMode == DailyMarketDataManualSymbolSelectionMode.ALL
            ? DailyMarketDataManualSymbolSelectionMode.ALL.name()
            : csv(symbols);
        this.sourceIntervals = csv(sourceIntervals);
        this.quoteAssets = csv(quoteAssets);
        this.status = DailyMarketDataManualRequestStatus.QUEUED;
        this.requestedByUserId = requestedByUserId;
        this.requestedByEmail = requestedByEmail;
        this.requestReason = requestReason;
        this.createdAt = createdAt;
    }

    public static DailyMarketDataManualRequest monthly(
        YearMonth targetMonth,
        List<String> marketTypes,
        DailyMarketDataManualSymbolSelectionMode symbolSelectionMode,
        List<String> symbols,
        Long requestedByUserId,
        String requestedByEmail,
        String requestReason,
        Instant createdAt
    ) {
        DailyMarketDataManualRequest request = new DailyMarketDataManualRequest(
            null, marketTypes, symbolSelectionMode, symbols, List.of("5m", "1h", "1d"), List.of("USDT"),
            requestedByUserId, requestedByEmail, requestReason, createdAt
        );
        request.periodType = DailyMarketDataManualRequestPeriodType.MONTHLY;
        request.targetMonth = targetMonth.atDay(1);
        return request;
    }

    public Long getId() { return id; }
    public DailyMarketDataManualRequestPeriodType getPeriodType() { return periodType; }
    public LocalDate getTargetDay() { return targetDay; }
    public LocalDate getTargetMonth() { return targetMonth; }
    public List<String> getMarketTypes() { return values(marketTypes); }
    public DailyMarketDataManualSymbolSelectionMode getSymbolSelectionMode() {
        return DailyMarketDataManualSymbolSelectionMode.ALL.name().equals(symbols)
            ? DailyMarketDataManualSymbolSelectionMode.ALL
            : DailyMarketDataManualSymbolSelectionMode.EXPLICIT;
    }
    public List<String> getSymbols() {
        return getSymbolSelectionMode() == DailyMarketDataManualSymbolSelectionMode.ALL
            ? List.of()
            : values(symbols);
    }
    public List<String> getSourceIntervals() { return values(sourceIntervals); }
    public List<String> getQuoteAssets() { return values(quoteAssets); }
    public DailyMarketDataManualRequestStatus getStatus() { return status; }
    public Long getRequestedByUserId() { return requestedByUserId; }
    public String getRequestedByEmail() { return requestedByEmail; }
    public String getRequestReason() { return requestReason; }
    public String getLaunchErrorMessage() { return launchErrorMessage; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLaunchRequestedAt() { return launchRequestedAt; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getCompletedAt() { return completedAt; }

    public void markLaunchRequested(Instant at) {
        status = DailyMarketDataManualRequestStatus.LAUNCH_REQUESTED;
        launchRequestedAt = at;
        launchErrorMessage = null;
    }

    public void markQueued() {
        status = DailyMarketDataManualRequestStatus.QUEUED;
        launchRequestedAt = null;
        launchErrorMessage = null;
    }

    public void markLaunchFailed(String message, Instant at) {
        status = DailyMarketDataManualRequestStatus.LAUNCH_FAILED;
        launchRequestedAt = at;
        launchErrorMessage = truncate(message, 2000);
    }

    public void markWaitingForLock() {
        status = DailyMarketDataManualRequestStatus.WAITING_FOR_LOCK;
    }

    public void markRunning(Instant at) {
        status = DailyMarketDataManualRequestStatus.RUNNING;
        if (startedAt == null) startedAt = at;
        launchErrorMessage = null;
    }

    public void complete(boolean successful, boolean completedWithWarnings, Instant at, String errorMessage) {
        status = !successful
            ? DailyMarketDataManualRequestStatus.FAILED
            : completedWithWarnings
                ? DailyMarketDataManualRequestStatus.COMPLETED_WITH_WARNINGS
                : DailyMarketDataManualRequestStatus.COMPLETED;
        completedAt = at;
        launchErrorMessage = successful ? null : truncate(errorMessage, 2000);
    }

    private static String csv(List<String> values) {
        if (values == null || values.isEmpty()) throw new IllegalArgumentException("Manual request scope is empty.");
        return String.join(",", values);
    }

    private static List<String> values(String csv) {
        return Arrays.stream(csv.split(",")).filter(value -> !value.isBlank()).toList();
    }

    private static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) return value;
        return value.substring(0, maxLength);
    }
}
