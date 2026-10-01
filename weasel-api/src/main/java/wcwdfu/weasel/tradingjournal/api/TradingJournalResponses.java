package wcwdfu.weasel.tradingjournal.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class TradingJournalResponses {

    private TradingJournalResponses() {
    }

    public record Connection(
        String exchange,
        String marketType,
        String apiKeyFingerprint,
        String status,
        Instant lastSyncedAt,
        Instant connectedAt,
        UUID activeSyncId,
        UUID resumableSyncId,
        String journalTier,
        JournalLimits limits,
        UUID lastSyncId,
        HistoryBackfill historyBackfill
    ) {
    }

    public record JournalLimits(int historyYears, int maxFills, int maxLedgerEvents) {
    }

    public record HistoryBackfill(UUID syncId, String status, int remainingWindows, Instant retryAt) { }

    public record Sync(
        UUID syncId, String type, String status, Instant from, Instant to,
        int importedFills, int importedLedgerEvents, int importedDeposits, int importedWithdrawals,
        String errorCode, List<String> enabledPermissions,
        int completedWindows, int totalWindows, List<SyncWindow> windows,
        Instant createdAt, Instant startedAt, Instant completedAt, Instant retryAt
    ) {
    }

    public record SyncWindow(
        String kind, Instant from, Instant to, String status, int attemptCount, String errorCode
    ) {
    }

    public sealed interface EpisodeCollection permits EpisodeList, EpisodePage {
        List<Episode> items();
    }

    public record EpisodeList(List<Episode> items, String nextCursor, boolean hasMore)
        implements EpisodeCollection {
    }

    public record EpisodePage(
        List<Episode> items, int page, int size, long totalItems, long totalPages,
        boolean hasPrevious, boolean hasNext
    ) implements EpisodeCollection {
    }

    public sealed interface LedgerCollection permits LedgerList, LedgerPage {
        List<LedgerEvent> items();
    }

    public record LedgerList(List<LedgerEvent> items, String nextCursor, boolean hasMore)
        implements LedgerCollection {
    }

    public record LedgerPage(
        List<LedgerEvent> items, int page, int size, long totalItems, long totalPages,
        boolean hasPrevious, boolean hasNext
    ) implements LedgerCollection {
    }

    public record LedgerEvent(
        long id, long transactionId, String eventType, String incomeType, String asset, String symbol,
        BigDecimal amount, long occurredAtEpochMs, Instant occurredAt
    ) {
    }

    public record WalletTransactionPage(
        List<WalletTransaction> items,
        int page,
        int size,
        long totalItems,
        long totalPages,
        boolean hasPrevious,
        boolean hasNext
    ) {
    }

    public record WalletTransaction(
        long id,
        String direction,
        String recordId,
        String asset,
        BigDecimal amount,
        BigDecimal withdrawalFee,
        String network,
        String statusOriginal,
        String statusNormalized,
        String txId,
        Instant occurredAt,
        Instant completedAt
    ) {
    }

    public record Episode(
        long id, String symbol, String marketType, String positionSide, String direction, String status,
        Instant openedAt, Instant closedAt, BigDecimal entryQuantity, BigDecimal exitQuantity,
        BigDecimal averageEntryPrice, BigDecimal averageExitPrice, int fillCount,
        BigDecimal realizedPnl, BigDecimal commission, BigDecimal fundingFee, BigDecimal netPnl,
        String pnlAsset, Map<String, String> commissionByAsset, boolean financialsComplete,
        String fundingAllocationStatus, String outcome, String memo, boolean important, boolean hidden,
        BigDecimal entryNotional, Integer leverage, BigDecimal entryInitialMargin, EpisodePreview preview
    ) {
        public Episode(
            long id, String symbol, String positionSide, String direction, String status,
            Instant openedAt, Instant closedAt, BigDecimal entryQuantity, BigDecimal exitQuantity,
            BigDecimal averageEntryPrice, BigDecimal averageExitPrice, int fillCount,
            BigDecimal realizedPnl, BigDecimal commission, BigDecimal fundingFee, BigDecimal netPnl,
            String pnlAsset, Map<String, String> commissionByAsset, boolean financialsComplete,
            String fundingAllocationStatus, String outcome, String memo, boolean important, boolean hidden
        ) {
            this(
                id, symbol, "USD_M_FUTURES", positionSide, direction, status, openedAt, closedAt, entryQuantity,
                exitQuantity, averageEntryPrice, averageExitPrice, fillCount, realizedPnl, commission,
                fundingFee, netPnl, pnlAsset, commissionByAsset, financialsComplete,
                fundingAllocationStatus, outcome, memo, important, hidden,
                entryQuantity == null || averageEntryPrice == null
                    ? null : entryQuantity.multiply(averageEntryPrice), null, null, null
            );
        }

        public Episode(
            long id, String symbol, String positionSide, String direction, String status,
            Instant openedAt, Instant closedAt, BigDecimal entryQuantity, BigDecimal exitQuantity,
            BigDecimal averageEntryPrice, BigDecimal averageExitPrice, int fillCount,
            BigDecimal realizedPnl, BigDecimal commission, BigDecimal fundingFee, BigDecimal netPnl,
            String pnlAsset, Map<String, String> commissionByAsset, boolean financialsComplete,
            String fundingAllocationStatus, String outcome, String memo
        ) {
            this(
                id, symbol, positionSide, direction, status, openedAt, closedAt, entryQuantity,
                exitQuantity, averageEntryPrice, averageExitPrice, fillCount, realizedPnl, commission,
                fundingFee, netPnl, pnlAsset, commissionByAsset, financialsComplete,
                fundingAllocationStatus, outcome, memo, false, false
            );
        }
    }

    public record EpisodePreview(
        String timeframe, List<Candle> candles, FillMarker entryMarker, FillMarker exitMarker
    ) {
    }

    public record EpisodeState(
        long episodeId, boolean important, boolean hidden, ImportantUsage importantUsage
    ) {
    }

    public record ImportantUsage(long current, Integer limit, boolean unlimited) {
    }

    public record HiddenEpisodeCounts(String groupTimeZone, List<HiddenEpisodeCount> counts) {
    }

    public record HiddenEpisodeCount(LocalDate date, long count) {
    }

    public record EpisodeCalendar(int year, String groupTimeZone, List<EpisodeCalendarDay> days) {
    }

    public record EpisodeCalendarDay(
        LocalDate date, Long fromEpochMs, Long toEpochMs, long episodeCount,
        Map<String, BigDecimal> netPnlByAsset
    ) {
    }

    public record EpisodeDetail(Episode episode, List<Event> events, List<PresentationAction> actions) {
    }

    public record Event(
        int sequence, String type, BigDecimal allocatedQuantity, BigDecimal positionQuantityAfter,
        BigDecimal allocatedRealizedPnl, BigDecimal allocatedCommission, Fill fill,
        Map<String, Chart> charts
    ) {
    }

    public record Fill(
        long id, long tradeId, long orderId, long executedAtEpochMs, Instant executedAt,
        String side, String positionSide, BigDecimal price, BigDecimal quantity,
        BigDecimal quoteQuantity, BigDecimal commission, String commissionAsset,
        BigDecimal realizedPnl, boolean maker
    ) {
    }

    public record Chart(
        String timeframe,
        FillMarker marker,
        List<Candle> candles,
        int continuationStartIndex,
        FillMarker finalExitMarker,
        ChartContinuationStatus continuationStatus
    ) {
    }

    public enum ChartContinuationStatus {
        NONE,
        FINAL_EXIT_INCLUDED,
        CAPPED_120,
        OPEN_POSITION_120
    }

    public record FillMarker(long executedAtEpochMs, BigDecimal price) {
    }

    public record PresentationAction(
        String id,
        int sequence,
        String type,
        long orderId,
        int fillCount,
        BigDecimal totalAllocatedQuantity,
        BigDecimal weightedAveragePrice,
        BigDecimal summedAllocatedRealizedPnl,
        BigDecimal summedAllocatedCommission,
        long firstExecutedAtEpochMs,
        long lastExecutedAtEpochMs,
        BigDecimal positionQuantityAfter,
        boolean aggregated,
        int representativeEventSequence,
        Map<String, Chart> charts
    ) {
    }

    public record Candle(
        long openTimeEpochSeconds, long closeTimeEpochSeconds, BigDecimal open, BigDecimal high,
        BigDecimal low, BigDecimal close, BigDecimal volume
    ) {
    }

    public record Summary(
        Instant from, Instant to, BigDecimal realizedPnl, BigDecimal commission,
        BigDecimal fundingFee, BigDecimal deposits, BigDecimal withdrawals,
        BigDecimal netChange, List<SummaryPoint> cumulative
    ) {
    }

    public record SummaryPoint(
        Instant time, BigDecimal realizedPnl, BigDecimal commission, BigDecimal fundingFee,
        BigDecimal deposits, BigDecimal withdrawals, BigDecimal netChange, BigDecimal cumulativeNetChange
    ) {
    }

    public record SymbolSummary(List<SymbolProfitLoss> items) {
    }

    public record SymbolProfitLoss(
        String symbol, String pnlAsset, long closedEpisodeCount, BigDecimal grossProfit,
        BigDecimal grossLoss, BigDecimal netPnl, long incompleteFinancialEpisodeCount
    ) {
    }

    public record Error(String code, String message, Map<String, Object> details) {
    }
}
