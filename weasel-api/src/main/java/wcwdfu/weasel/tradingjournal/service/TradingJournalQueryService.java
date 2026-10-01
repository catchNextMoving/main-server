package wcwdfu.weasel.tradingjournal.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import wcwdfu.weasel.tradingjournal.api.TradingJournalResponses;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator.ActionDraft;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator.ActionEvent;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ConnectionRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DailyFinancialRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.EpisodeRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.EventRecord;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy;

@Service
@Transactional(readOnly = true)
public class TradingJournalQueryService {

    private static final int DEFAULT_LIMIT = 30;
    private static final int MAX_LIMIT = 100;
    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int CHART_CANDLE_LIMIT = 240;
    private static final int ENTRY_CONTINUATION_CANDLE_LIMIT = 120;
    private static final int PREVIEW_CANDLE_LIMIT = 120;
    private static final List<String> FULL_CHART_TIMEFRAMES = List.of("5m", "1h", "4h", "1d", "1w");
    private final TradingJournalRepository repository;
    private final ObjectMapper objectMapper;
    private final PositionEpisodeActionAggregator actionAggregator;
    private final TradingJournalPolicyService policyService;
    private final Clock clock;

    public TradingJournalQueryService(
        TradingJournalRepository repository,
        ObjectMapper objectMapper,
        PositionEpisodeActionAggregator actionAggregator,
        TradingJournalPolicyService policyService,
        Clock clock
    ) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.actionAggregator = actionAggregator;
        this.policyService = policyService;
        this.clock = clock;
    }

    public TradingJournalResponses.Connection connection(long userAccountId) {
        ConnectionRecord connection = repository.findConnection(userAccountId).orElseThrow(() ->
            new TradingJournalApiException(HttpStatus.NOT_FOUND, "TRADING_CONNECTION_NOT_FOUND",
                "Binance USD-M connection was not found."));
        JournalPolicy policy = policyService.resolve(userAccountId);
        return new TradingJournalResponses.Connection(
            "BINANCE", "USD_M_FUTURES", connection.fingerprint(), connection.status(),
            connection.lastSyncedAt(), connection.createdAt(), repository.findActiveJobId(connection.id()).orElse(null),
            repository.findWaitingFullJobId(connection.id()).orElse(null),
            policy.tier().name(), new TradingJournalResponses.JournalLimits(
                policy.historyYears(), policy.maxFills(), policy.maxLedgerEvents()
            ), repository.findLastForegroundJobId(connection.id()).orElse(null),
            repository.findHistoryBackfill(connection.id()).map(history -> new TradingJournalResponses.HistoryBackfill(
                history.id(), history.status(), history.remainingWindows(), history.retryAt()
            )).orElse(null)
        );
    }

    public TradingJournalResponses.Sync job(long userAccountId, java.util.UUID jobId) {
        ConnectionRecord connection = requireConnectionForRead(userAccountId);
        var job = repository.findJob(connection.id(), jobId).orElseThrow(() ->
            new TradingJournalApiException(HttpStatus.NOT_FOUND, "TRADING_SYNC_NOT_FOUND",
                "Trading journal sync was not found."));
        var windows = repository.findDownloadWindows(jobId).stream()
            .map(window -> new TradingJournalResponses.SyncWindow(
                window.kind(), window.from(), window.to(), window.status(), window.attemptCount(), window.errorCode()
            )).toList();
        int completedWindows = (int) windows.stream()
            .filter(window -> "IMPORTED".equals(window.status()))
            .count();
        return new TradingJournalResponses.Sync(
            job.id(), job.type(), job.status(), job.from(), job.to(), job.importedFills(),
            job.importedLedgerEvents(), job.importedDeposits(), job.importedWithdrawals(),
            job.errorCode(), job.enabledPermissions(), completedWindows, windows.size(), windows,
            job.createdAt(), job.startedAt(), job.completedAt(),
            "WAITING_RATE_LIMIT".equals(job.status()) ? repository.findRateLimitRetryAt(jobId).orElse(null)
                : "WAITING_QUOTA".equals(job.status()) || "PARTIALLY_COMPLETED".equals(job.status())
                    ? repository.findArchiveRetryAt(jobId).orElse(null) : null
        );
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TradingJournalResponses.EpisodeCollection episodes(
        long userAccountId,
        Long fromEpochMs,
        Long toEpochMs,
        Integer requestedLimit,
        String cursor,
        Integer requestedPage,
        Integer requestedSize,
        String symbol,
        String positionSide,
        String outcome
    ) {
        return episodes(
            userAccountId, fromEpochMs, toEpochMs, requestedLimit, cursor, requestedPage, requestedSize,
            symbol, positionSide, outcome, null, null
        );
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TradingJournalResponses.EpisodeCollection episodes(
        long userAccountId,
        Long fromEpochMs,
        Long toEpochMs,
        Integer requestedLimit,
        String cursor,
        Integer requestedPage,
        Integer requestedSize,
        String symbol,
        String positionSide,
        String outcome,
        Boolean important,
        String visibility
    ) {
        return episodes(
            userAccountId, fromEpochMs, toEpochMs, requestedLimit, cursor, requestedPage, requestedSize,
            symbol, positionSide, outcome, important, visibility, false
        );
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TradingJournalResponses.EpisodeCollection episodes(
        long userAccountId,
        Long fromEpochMs,
        Long toEpochMs,
        Integer requestedLimit,
        String cursor,
        Integer requestedPage,
        Integer requestedSize,
        String symbol,
        String positionSide,
        String outcome,
        Boolean important,
        String visibility,
        boolean includePreview
    ) {
        JournalPolicy policy = policyService.resolve(userAccountId);
        Instant cutoff = policyService.cutoff(policy, clock.instant());
        String normalizedSymbol = normalizeOptional(symbol);
        String normalizedPositionSide = normalizeEnum(positionSide, List.of("BOTH", "LONG", "SHORT"), "positionSide");
        String normalizedOutcome = normalizeEnum(outcome, List.of("PROFIT", "LOSS", "BREAKEVEN"), "outcome");
        String normalizedVisibility = visibility == null || visibility.isBlank()
            ? "VISIBLE" : normalizeEnum(visibility, List.of("VISIBLE", "HIDDEN", "ALL"), "visibility");
        if (requestedPage != null) {
            QueryRange pageRange = policyEpisodePageRange(validatePageMode(
                fromEpochMs, toEpochMs, requestedLimit, cursor, requestedPage, requestedSize
            ), cutoff, policy, important);
            ConnectionRecord connection = requireConnectionForRead(userAccountId);
            int size = requestedSize == null ? DEFAULT_PAGE_SIZE : requestedSize;
            long totalItems = repository.countEpisodes(
                connection.id(), pageRange.from(), pageRange.to(),
                normalizedSymbol, normalizedPositionSide, normalizedOutcome, important, normalizedVisibility
            );
            long totalPages = totalPages(totalItems, size);
            List<EpisodeRecord> rows = requestedPage > totalPages
                ? List.of()
                : repository.findEpisodePage(
                    connection.id(), pageRange.from(), pageRange.to(), normalizedSymbol,
                    normalizedPositionSide, normalizedOutcome, important, normalizedVisibility,
                    size, offset(requestedPage, size)
                );
            return new TradingJournalResponses.EpisodePage(
                rows.stream().map(row -> episode(row, includePreview)).toList(),
                requestedPage, size, totalItems, totalPages,
                requestedPage > 1 && totalPages > 0, requestedPage < totalPages
            );
        }
        if (requestedSize != null) invalid("size requires page.");
        QueryRange range = Boolean.TRUE.equals(important)
            ? validateImportantRange(fromEpochMs, toEpochMs, cutoff, policy)
            : validateRange(fromEpochMs, toEpochMs, cutoff, policy);
        ConnectionRecord connection = requireConnectionForRead(userAccountId);
        Instant from = range.from();
        Instant to = range.to();
        int limit = requestedLimit == null ? DEFAULT_LIMIT : requestedLimit;
        if (limit < 1 || limit > MAX_LIMIT) invalid("limit must be between 1 and 100.");
        String filterHash = filterHash(
            fromEpochMs, toEpochMs, normalizedSymbol, normalizedPositionSide, normalizedOutcome,
            important, normalizedVisibility
        );
        Cursor decoded = cursor == null || cursor.isBlank() ? null : decodeCursor(cursor, filterHash);
        long snapshot = decoded == null ? repository.maxEpisodeId(connection.id()) : decoded.snapshotMaxId();
        List<EpisodeRecord> rows = repository.findEpisodes(
            connection.id(), snapshot, from, to,
            decoded == null ? null : Instant.ofEpochMilli(decoded.openedAtEpochMs()),
            decoded == null ? null : decoded.episodeId(),
            normalizedSymbol,
            normalizedPositionSide,
            normalizedOutcome,
            important,
            normalizedVisibility,
            limit + 1
        );
        boolean hasMore = rows.size() > limit;
        List<EpisodeRecord> page = hasMore ? rows.subList(0, limit) : rows;
        String next = hasMore ? encodeCursor(new Cursor(
            1, snapshot, page.getLast().openedAt().toEpochMilli(), page.getLast().id(), filterHash
        )) : null;
        return new TradingJournalResponses.EpisodeList(
            page.stream().map(row -> episode(row, includePreview)).toList(), next, hasMore
        );
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TradingJournalResponses.LedgerCollection ledger(
        long userAccountId,
        Long fromEpochMs,
        Long toEpochMs,
        Integer requestedLimit,
        String cursor,
        Integer requestedPage,
        Integer requestedSize,
        String eventType
    ) {
        JournalPolicy policy = policyService.resolve(userAccountId);
        Instant cutoff = policyService.cutoff(policy, clock.instant());
        String normalizedType = normalizeEnum(
            eventType, List.of("FUNDING_FEE", "FUTURES_WALLET_TRANSFER", "OTHER"), "eventType"
        );
        if (requestedPage != null) {
            QueryRange pageRange = policyPageRange(validatePageMode(
                fromEpochMs, toEpochMs, requestedLimit, cursor, requestedPage, requestedSize
            ), cutoff, policy);
            ConnectionRecord connection = requireConnectionForRead(userAccountId);
            int size = requestedSize == null ? DEFAULT_PAGE_SIZE : requestedSize;
            long totalItems = repository.countLedgerEvents(
                connection.id(), pageRange.from(), pageRange.to(), normalizedType
            );
            long totalPages = totalPages(totalItems, size);
            var rows = requestedPage > totalPages
                ? List.<TradingJournalRepository.LedgerEventRecord>of()
                : repository.findLedgerEventPage(
                    connection.id(), pageRange.from(), pageRange.to(), normalizedType,
                    size, offset(requestedPage, size)
                );
            return new TradingJournalResponses.LedgerPage(
                rows.stream().map(this::ledgerEvent).toList(), requestedPage, size, totalItems, totalPages,
                requestedPage > 1 && totalPages > 0, requestedPage < totalPages
            );
        }
        if (requestedSize != null) invalid("size requires page.");
        QueryRange range = validateRange(fromEpochMs, toEpochMs, cutoff, policy);
        ConnectionRecord connection = requireConnectionForRead(userAccountId);
        Instant from = range.from();
        Instant to = range.to();
        int limit = requestedLimit == null ? DEFAULT_LIMIT : requestedLimit;
        if (limit < 1 || limit > MAX_LIMIT) invalid("limit must be between 1 and 100.");
        String filterHash = filterHash(fromEpochMs, toEpochMs, normalizedType);
        Cursor decoded = cursor == null || cursor.isBlank() ? null : decodeCursor(cursor, filterHash);
        long snapshot = decoded == null ? repository.maxLedgerEventId(connection.id()) : decoded.snapshotMaxId();
        var rows = repository.findLedgerEvents(
            connection.id(), snapshot, from, to,
            decoded == null ? null : Instant.ofEpochMilli(decoded.openedAtEpochMs()),
            decoded == null ? null : decoded.episodeId(), normalizedType, limit + 1
        );
        boolean hasMore = rows.size() > limit;
        var page = hasMore ? rows.subList(0, limit) : rows;
        String next = hasMore ? encodeCursor(new Cursor(
            1, snapshot, page.getLast().occurredAt().toEpochMilli(), page.getLast().id(), filterHash
        )) : null;
        return new TradingJournalResponses.LedgerList(page.stream().map(this::ledgerEvent).toList(), next, hasMore);
    }

    public TradingJournalResponses.EpisodeDetail detail(long userAccountId, long episodeId) {
        return detail(userAccountId, episodeId, true);
    }

    public TradingJournalResponses.EpisodeDetail detail(long userAccountId, long episodeId, boolean includeEventCharts) {
        ConnectionRecord connection = requireConnectionForRead(userAccountId);
        JournalPolicy policy = policyService.resolve(userAccountId);
        Instant cutoff = policyService.cutoff(policy, clock.instant());
        EpisodeRecord episode = repository.findEpisode(connection.id(), episodeId).orElseThrow(() ->
            new TradingJournalApiException(HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                "Trading episode was not found."));
        if (episode.openedAt().isBefore(cutoff) && !episode.important()) {
            throw new TradingJournalApiException(HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                "Trading episode was not found.");
        }
        List<EventRecord> eventRecords = repository.findEpisodeEvents(connection.id(), episodeId);
        List<TradingJournalResponses.Event> events = eventRecords.stream()
            .map(event -> event(episode, event, includeEventCharts))
            .toList();
        Map<Integer, EventRecord> eventRecordsBySequence = eventRecords.stream()
            .collect(java.util.stream.Collectors.toMap(EventRecord::sequence, event -> event));
        Map<Integer, TradingJournalResponses.Event> eventsBySequence = includeEventCharts
            ? events.stream().collect(java.util.stream.Collectors.toMap(TradingJournalResponses.Event::sequence, event -> event))
            : Map.of();
        List<ActionDraft> actionDrafts = actionAggregator.aggregate(eventRecords.stream()
                .map(event -> new ActionEvent(
                    event.sequence(), event.type(), event.orderId(), event.executedAtEpochMs(), event.price(),
                    event.allocatedQuantity(), event.allocatedRealizedPnl(), event.allocatedCommission(),
                    event.positionQuantityAfter()
                ))
                .toList());
        ActionDraft finalExitAction = actionDrafts.stream()
            .filter(action -> "FINAL_EXIT".equals(action.type()))
            .findFirst()
            .orElse(null);
        var actions = actionDrafts.stream()
            .map(action -> {
                Map<String, TradingJournalResponses.Chart> sourceCharts = Map.of();
                if (!"INITIAL_ENTRY".equals(action.type())) {
                    sourceCharts = includeEventCharts
                        ? eventsBySequence.get(action.representativeEventSequence()).charts()
                        : eventCharts(episode, eventRecordsBySequence.get(action.representativeEventSequence()));
                }
                return new TradingJournalResponses.PresentationAction(
                    actionId(episode.id(), action), action.sequence(), action.type(), action.orderId(), action.fillCount(),
                    action.totalAllocatedQuantity(), action.weightedAveragePrice(),
                    action.summedAllocatedRealizedPnl(), action.summedAllocatedCommission(),
                    action.firstExecutedAtEpochMs(), action.lastExecutedAtEpochMs(),
                    action.positionQuantityAfter(), action.aggregated(), action.representativeEventSequence(),
                    actionCharts(episode, action, finalExitAction, sourceCharts)
                );
            })
            .toList();
        return new TradingJournalResponses.EpisodeDetail(episode(episode), events, actions);
    }

    private String actionId(long episodeId, ActionDraft action) {
        return episodeId + ":" + action.firstEventSequence() + "-" + action.representativeEventSequence();
    }

    private Map<String, TradingJournalResponses.Chart> actionCharts(
        EpisodeRecord episode,
        ActionDraft action,
        ActionDraft finalExitAction,
        Map<String, TradingJournalResponses.Chart> sourceCharts
    ) {
        if ("INITIAL_ENTRY".equals(action.type())) {
            return initialEntryActionCharts(episode, action, finalExitAction);
        }
        Map<String, TradingJournalResponses.Chart> charts = new LinkedHashMap<>();
        var marker = new TradingJournalResponses.FillMarker(
            action.lastExecutedAtEpochMs(), action.weightedAveragePrice()
        );
        sourceCharts.forEach((timeframe, chart) -> charts.put(
            timeframe,
            new TradingJournalResponses.Chart(
                timeframe, marker, chart.candles(), chart.candles().size(), null,
                TradingJournalResponses.ChartContinuationStatus.NONE
            )
        ));
        return charts;
    }

    private Map<String, TradingJournalResponses.Chart> initialEntryActionCharts(
        EpisodeRecord episode,
        ActionDraft action,
        ActionDraft finalExitAction
    ) {
        Map<String, TradingJournalResponses.Chart> charts = new LinkedHashMap<>();
        Instant entryAt = Instant.ofEpochMilli(action.lastExecutedAtEpochMs());
        Instant finalExitAt = finalExitAction == null
            ? episode.closedAt()
            : Instant.ofEpochMilli(finalExitAction.lastExecutedAtEpochMs());
        boolean openPosition = episode.closedAt() == null;
        var entryMarker = new TradingJournalResponses.FillMarker(
            action.lastExecutedAtEpochMs(), action.weightedAveragePrice()
        );
        for (String timeframe : FULL_CHART_TIMEFRAMES) {
            var context = repository.findCandles(
                episode.marketSymbolId(), timeframe, entryAt, CHART_CANDLE_LIMIT
            );
            var continuation = repository.findCandlesAfter(
                episode.marketSymbolId(), timeframe, entryAt, finalExitAt, ENTRY_CONTINUATION_CANDLE_LIMIT
            );
            List<TradingJournalResponses.Candle> candles = new ArrayList<>(context.size() + continuation.size());
            context.stream().map(this::candle).forEach(candles::add);
            int continuationStartIndex = candles.size();
            continuation.stream().map(this::candle).forEach(candles::add);
            boolean finalExitIncluded = !openPosition && finalExitAction != null
                && (context.stream().anyMatch(candle -> contains(candle, finalExitAt))
                    || continuation.stream().anyMatch(candle -> contains(candle, finalExitAt)));
            TradingJournalResponses.FillMarker finalExitMarker = finalExitIncluded
                ? new TradingJournalResponses.FillMarker(
                    finalExitAction.lastExecutedAtEpochMs(), finalExitAction.weightedAveragePrice()
                )
                : null;
            TradingJournalResponses.ChartContinuationStatus continuationStatus = openPosition
                ? TradingJournalResponses.ChartContinuationStatus.OPEN_POSITION_120
                : finalExitIncluded
                    ? TradingJournalResponses.ChartContinuationStatus.FINAL_EXIT_INCLUDED
                    : TradingJournalResponses.ChartContinuationStatus.CAPPED_120;
            charts.put(timeframe, new TradingJournalResponses.Chart(
                timeframe, entryMarker, List.copyOf(candles), continuationStartIndex,
                finalExitMarker, continuationStatus
            ));
        }
        return charts;
    }

    private boolean contains(TradingJournalRepository.CandleRecord candle, Instant executedAt) {
        return !executedAt.isBefore(candle.openTime()) && !executedAt.isAfter(candle.closeTime());
    }

    private TradingJournalResponses.Candle candle(TradingJournalRepository.CandleRecord candle) {
        return new TradingJournalResponses.Candle(
            candle.openTime().getEpochSecond(), candle.closeTime().getEpochSecond(), candle.open(),
            candle.high(), candle.low(), candle.close(), candle.volume()
        );
    }

    @Transactional
    public void updateMemo(long userAccountId, long episodeId, String memo) {
        ConnectionRecord connection = requireConnectionForRead(userAccountId);
        JournalPolicy policy = policyService.resolve(userAccountId);
        Instant cutoff = policyService.cutoff(policy, clock.instant());
        EpisodeRecord episode = repository.findEpisode(connection.id(), episodeId).orElseThrow(() ->
            new TradingJournalApiException(HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                "Trading episode was not found."));
        if (episode.openedAt().isBefore(cutoff) && !episode.important()) {
            throw new TradingJournalApiException(HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                "Trading episode was not found.");
        }
        String normalized = memo == null || memo.isBlank() ? null : memo.trim();
        if (normalized != null && normalized.length() > 4_000) invalid("memo must be at most 4000 characters.");
        try {
            repository.updateMemo(connection.id(), episodeId, normalized);
        } catch (org.springframework.dao.EmptyResultDataAccessException exception) {
            throw new TradingJournalApiException(HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                "Trading episode was not found.");
        }
    }

    @Transactional
    public TradingJournalResponses.EpisodeState updateEpisodeState(
        long userAccountId,
        long episodeId,
        Boolean important,
        Boolean hidden
    ) {
        if (important == null && hidden == null) invalid("important or hidden must be provided.");
        ConnectionRecord connection = requireConnectionForRead(userAccountId);
        JournalPolicy policy = policyService.resolve(userAccountId);
        repository.lockUserAccount(userAccountId);
        repository.lockConnection(connection.id());
        EpisodeRecord episode = repository.findEpisode(connection.id(), episodeId).orElseThrow(() ->
            new TradingJournalApiException(HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                "Trading episode was not found."));
        Instant cutoff = policyService.cutoff(policy, clock.instant());
        if (episode.openedAt().isBefore(cutoff) && !episode.important() && Boolean.TRUE.equals(important)) {
            throw new TradingJournalApiException(HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                "Trading episode was not found.");
        }
        long current = repository.countImportantEpisodesForUser(userAccountId);
        try {
            repository.updateEpisodeState(connection.id(), episodeId, important, hidden);
        } catch (org.springframework.dao.EmptyResultDataAccessException exception) {
            throw new TradingJournalApiException(HttpStatus.NOT_FOUND, "TRADING_EPISODE_NOT_FOUND",
                "Trading episode was not found.");
        }
        boolean updatedImportant = important == null ? episode.important() : important;
        boolean updatedHidden = hidden == null ? episode.hidden() : hidden;
        long updatedCount = updatedImportant == episode.important()
            ? current : current + (updatedImportant ? 1 : -1);
        return new TradingJournalResponses.EpisodeState(
            episodeId,
            updatedImportant,
            updatedHidden,
            importantUsage(updatedCount)
        );
    }

    public TradingJournalResponses.HiddenEpisodeCounts hiddenEpisodeCounts(
        long userAccountId,
        Long fromEpochMs,
        Long toEpochMs,
        String symbol,
        String positionSide,
        String outcome,
        Boolean important,
        String groupTimeZone
    ) {
        JournalPolicy policy = policyService.resolve(userAccountId);
        Instant cutoff = policyService.cutoff(policy, clock.instant());
        QueryRange range = optionalEpisodeRange(fromEpochMs, toEpochMs, cutoff, policy, important);
        String normalizedSymbol = normalizeOptional(symbol);
        String normalizedPositionSide = normalizeEnum(positionSide, List.of("BOTH", "LONG", "SHORT"), "positionSide");
        String normalizedOutcome = normalizeEnum(outcome, List.of("PROFIT", "LOSS", "BREAKEVEN"), "outcome");
        String normalizedTimeZone;
        try {
            normalizedTimeZone = ZoneId.of(groupTimeZone).getId();
        } catch (RuntimeException exception) {
            invalid("groupTimeZone must be a valid IANA time zone.");
            return null;
        }
        ConnectionRecord connection = requireConnectionForRead(userAccountId);
        var counts = repository.countHiddenEpisodesByDate(
            connection.id(), range.from(), range.to(), normalizedSymbol, normalizedPositionSide,
            normalizedOutcome, important, normalizedTimeZone
        ).stream().map(record -> new TradingJournalResponses.HiddenEpisodeCount(
            record.date(), record.count()
        )).toList();
        return new TradingJournalResponses.HiddenEpisodeCounts(normalizedTimeZone, counts);
    }

    public TradingJournalResponses.EpisodeCalendar episodeCalendar(
        long userAccountId,
        int year,
        String symbol,
        String positionSide,
        String outcome,
        Boolean important,
        String visibility,
        String groupTimeZone
    ) {
        if (year < 1970 || year > 9998) invalid("year must be between 1970 and 9998.");
        String normalizedSymbol = normalizeOptional(symbol);
        String normalizedPositionSide = normalizeEnum(positionSide, List.of("BOTH", "LONG", "SHORT"), "positionSide");
        String normalizedOutcome = normalizeEnum(outcome, List.of("PROFIT", "LOSS", "BREAKEVEN"), "outcome");
        String normalizedVisibility = visibility == null || visibility.isBlank()
            ? "VISIBLE" : normalizeEnum(visibility, List.of("VISIBLE", "HIDDEN", "ALL"), "visibility");
        ZoneId zone;
        try {
            zone = ZoneId.of(groupTimeZone);
        } catch (RuntimeException exception) {
            invalid("groupTimeZone must be a valid IANA time zone.");
            return null;
        }
        JournalPolicy policy = policyService.resolve(userAccountId);
        Instant cutoff = policyService.cutoff(policy, clock.instant());
        Instant latest = clock.instant().plusMillis(1);
        LocalDate first = LocalDate.of(year, 1, 1);
        LocalDate afterLast = first.plusYears(1);
        Instant yearStart = first.atStartOfDay(zone).toInstant();
        Instant yearEnd = afterLast.atStartOfDay(zone).toInstant();
        Instant start = Boolean.TRUE.equals(important) || yearStart.isAfter(cutoff) ? yearStart : cutoff;
        Instant end = yearEnd.isBefore(latest) ? yearEnd : latest;
        ConnectionRecord connection = requireConnectionForRead(userAccountId);
        var aggregates = !start.isBefore(end) ? List.<TradingJournalRepository.EpisodeCalendarRecord>of()
            : repository.episodeCalendar(
                connection.id(), start, end, normalizedSymbol, normalizedPositionSide,
                normalizedOutcome, important, normalizedVisibility, zone.getId()
            );
        Map<LocalDate, Long> counts = new java.util.HashMap<>();
        Map<LocalDate, Map<String, BigDecimal>> pnlByDate = new java.util.HashMap<>();
        for (var aggregate : aggregates) {
            counts.merge(aggregate.date(), aggregate.count(), Long::sum);
            if (aggregate.pnlAsset() != null) {
                pnlByDate.computeIfAbsent(aggregate.date(), ignored -> new LinkedHashMap<>())
                    .merge(aggregate.pnlAsset(), aggregate.netPnl(), BigDecimal::add);
            }
        }
        List<TradingJournalResponses.EpisodeCalendarDay> days = new ArrayList<>(first.lengthOfYear());
        for (LocalDate date = first; date.isBefore(afterLast); date = date.plusDays(1)) {
            Instant dayStart = date.atStartOfDay(zone).toInstant();
            Instant dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant();
            Instant from = dayStart.isAfter(start) ? dayStart : start;
            Instant to = dayEnd.isBefore(end) ? dayEnd : end;
            boolean selectable = from.isBefore(to);
            days.add(new TradingJournalResponses.EpisodeCalendarDay(
                date, selectable ? from.toEpochMilli() : null, selectable ? to.toEpochMilli() : null,
                counts.getOrDefault(date, 0L), Map.copyOf(pnlByDate.getOrDefault(date, Map.of()))
            ));
        }
        return new TradingJournalResponses.EpisodeCalendar(year, zone.getId(), List.copyOf(days));
    }

    private TradingJournalResponses.ImportantUsage importantUsage(long current) {
        return new TradingJournalResponses.ImportantUsage(current, null, true);
    }

    public TradingJournalResponses.Summary summary(long userAccountId, Long fromEpochMs, Long toEpochMs) {
        JournalPolicy policy = policyService.resolve(userAccountId);
        Instant now = clock.instant();
        Instant cutoff = policyService.cutoff(policy, now);
        if ((fromEpochMs == null) != (toEpochMs == null)) invalid("from and to must be provided together.");
        QueryRange range = fromEpochMs == null
            ? new QueryRange(cutoff, now)
            : validateRange(fromEpochMs, toEpochMs, cutoff, policy);
        ConnectionRecord connection = requireConnectionForRead(userAccountId);
        Instant from = range.from();
        Instant to = range.to();
        TreeMap<Instant, MutableDaily> days = new TreeMap<>();
        merge(days, repository.dailyTradeFinancials(connection.id(), from, to));
        merge(days, repository.dailyFunding(connection.id(), from, to));
        for (var transfer : repository.dailyTransfers(connection.id(), from, to)) {
            MutableDaily day = days.computeIfAbsent(transfer.day(), ignored -> new MutableDaily());
            day.deposits = day.deposits.add(transfer.deposits());
            day.withdrawals = day.withdrawals.add(transfer.withdrawals());
        }
        BigDecimal cumulative = BigDecimal.ZERO;
        List<TradingJournalResponses.SummaryPoint> points = new ArrayList<>();
        for (var entry : days.entrySet()) {
            MutableDaily day = entry.getValue();
            BigDecimal deposits = day.deposits;
            BigDecimal withdrawals = day.withdrawals;
            BigDecimal net = day.realized.subtract(day.commission).add(day.funding)
                .add(deposits).subtract(withdrawals);
            cumulative = cumulative.add(net);
            points.add(new TradingJournalResponses.SummaryPoint(
                entry.getKey(), day.realized, day.commission, day.funding, deposits, withdrawals, net, cumulative
            ));
        }
        BigDecimal realized = sum(points, TradingJournalResponses.SummaryPoint::realizedPnl);
        BigDecimal commission = sum(points, TradingJournalResponses.SummaryPoint::commission);
        BigDecimal funding = sum(points, TradingJournalResponses.SummaryPoint::fundingFee);
        BigDecimal deposits = sum(points, TradingJournalResponses.SummaryPoint::deposits);
        BigDecimal withdrawals = sum(points, TradingJournalResponses.SummaryPoint::withdrawals);
        BigDecimal net = points.isEmpty() ? BigDecimal.ZERO : points.getLast().cumulativeNetChange();
        return new TradingJournalResponses.Summary(
            from, to, realized, commission, funding, deposits, withdrawals, net, points
        );
    }

    public TradingJournalResponses.SymbolSummary symbolSummary(long userAccountId) {
        ConnectionRecord connection = requireConnectionForRead(userAccountId);
        return new TradingJournalResponses.SymbolSummary(
            repository.findSymbolSummaries(connection.id()).stream().map(row ->
                new TradingJournalResponses.SymbolProfitLoss(
                    row.symbol(), row.pnlAsset(), row.closedEpisodeCount(), row.grossProfit(),
                    row.grossLoss(), row.netPnl(), row.incompleteFinancialEpisodeCount()
                )
            ).toList()
        );
    }

    public TradingJournalResponses.WalletTransactionPage walletTransactions(
        long userAccountId,
        Long fromEpochMs,
        Long toEpochMs,
        int page,
        int size,
        String direction
    ) {
        JournalPolicy policy = policyService.resolve(userAccountId);
        Instant cutoff = policyService.cutoff(policy, clock.instant());
        QueryRange range = policyPageRange(
            validatePageMode(fromEpochMs, toEpochMs, null, null, page, size), cutoff, policy
        );
        String normalizedDirection = normalizeEnum(
            direction, List.of("DEPOSIT", "WITHDRAWAL"), "direction"
        );
        ConnectionRecord connection = requireConnectionForRead(userAccountId);
        long totalItems = repository.countWalletTransactions(
            connection.id(), range.from(), range.to(), normalizedDirection
        );
        long totalPages = totalPages(totalItems, size);
        var rows = page > totalPages
            ? List.<TradingJournalRepository.WalletTransactionRecord>of()
            : repository.findWalletTransactionPage(
                connection.id(), range.from(), range.to(), normalizedDirection, size, offset(page, size)
            );
        return new TradingJournalResponses.WalletTransactionPage(
            rows.stream().map(row -> new TradingJournalResponses.WalletTransaction(
                row.id(), row.direction(), row.recordId(), row.asset(), row.amount(), row.withdrawalFee(),
                row.network(), row.statusOriginal(), row.statusNormalized(), row.txId(),
                row.occurredAt(), row.completedAt()
            )).toList(),
            page, size, totalItems, totalPages, page > 1 && totalPages > 0, page < totalPages
        );
    }

    private TradingJournalResponses.Event event(EpisodeRecord episode, EventRecord event, boolean includeCharts) {
        Map<String, TradingJournalResponses.Chart> charts = includeCharts ? eventCharts(episode, event) : Map.of();
        return new TradingJournalResponses.Event(
            event.sequence(), event.type(), event.allocatedQuantity(), event.positionQuantityAfter(),
            event.allocatedRealizedPnl(), event.allocatedCommission(),
            new TradingJournalResponses.Fill(
                event.fillId(), event.tradeId(), event.orderId(), event.executedAtEpochMs(), event.executedAt(),
                event.side(), event.positionSide(), event.price(), event.quantity(), event.quoteQuantity(),
                event.commission(), event.commissionAsset(), event.realizedPnl(), event.maker()
            ),
            charts
        );
    }

    private Map<String, TradingJournalResponses.Chart> eventCharts(EpisodeRecord episode, EventRecord event) {
        List<String> timeframes = "INITIAL_ENTRY".equals(event.type()) || "FINAL_EXIT".equals(event.type())
            ? FULL_CHART_TIMEFRAMES : List.of("5m");
        Map<String, TradingJournalResponses.Chart> charts = new LinkedHashMap<>();
        for (String timeframe : timeframes) {
            var candles = repository.findCandles(
                episode.marketSymbolId(), timeframe, event.executedAt(), CHART_CANDLE_LIMIT
            )
                .stream()
                .map(this::candle).toList();
            charts.put(timeframe, new TradingJournalResponses.Chart(
                timeframe,
                new TradingJournalResponses.FillMarker(event.executedAtEpochMs(), event.price()),
                candles,
                candles.size(),
                null,
                TradingJournalResponses.ChartContinuationStatus.NONE
            ));
        }
        return charts;
    }

    private TradingJournalResponses.Episode episode(EpisodeRecord episode) {
        return episode(episode, false);
    }

    private TradingJournalResponses.Episode episode(EpisodeRecord episode, boolean includePreview) {
        BigDecimal entryNotional = episode.entryQuantity() == null || episode.averageEntryPrice() == null
            ? null : episode.entryQuantity().multiply(episode.averageEntryPrice());
        return new TradingJournalResponses.Episode(
            episode.id(), episode.symbol(), "USD_M_FUTURES", episode.positionKey(), episode.direction(), episode.status(),
            episode.openedAt(), episode.closedAt(), episode.entryQuantity(), episode.exitQuantity(),
            episode.averageEntryPrice(), episode.averageExitPrice(), episode.fillCount(),
            episode.realizedPnl(), episode.commission(), episode.fundingFee(), episode.netPnl(),
            episode.pnlAsset(), parseMap(episode.commissionByAsset()), episode.financialsComplete(),
            episode.fundingAllocationStatus(), episode.outcome(), episode.memo() == null ? "" : episode.memo(),
            episode.important(), episode.hidden(), entryNotional, null, null,
            includePreview ? preview(episode) : null
        );
    }

    private TradingJournalResponses.EpisodePreview preview(EpisodeRecord episode) {
        Instant end = episode.closedAt();
        if (end == null) {
            var candles = repository.findCandles(
                episode.marketSymbolId(), "5m", clock.instant(), PREVIEW_CANDLE_LIMIT
            );
            if (candles.isEmpty()) return null;
            return new TradingJournalResponses.EpisodePreview(
                "5m", candles.stream().map(this::candle).toList(),
                candles.stream().anyMatch(candle -> contains(candle, episode.openedAt()))
                    ? new TradingJournalResponses.FillMarker(
                        episode.openedAt().toEpochMilli(), episode.initialEntryPrice() == null
                            ? episode.averageEntryPrice() : episode.initialEntryPrice()
                    ) : null,
                null
            );
        }
        for (String timeframe : FULL_CHART_TIMEFRAMES) {
            if (Duration.between(episode.openedAt(), end).compareTo(
                previewCandleDuration(timeframe).multipliedBy(PREVIEW_CANDLE_LIMIT)
            ) > 0) continue;
            var candles = repository.findCandles(
                episode.marketSymbolId(), timeframe, end, PREVIEW_CANDLE_LIMIT
            );
            if (!coversPreviewWindow(candles, episode.openedAt(), end, timeframe)) continue;
            return new TradingJournalResponses.EpisodePreview(
                timeframe, candles.stream().map(this::candle).toList(),
                new TradingJournalResponses.FillMarker(
                    episode.openedAt().toEpochMilli(), episode.initialEntryPrice() == null
                        ? episode.averageEntryPrice() : episode.initialEntryPrice()
                ),
                new TradingJournalResponses.FillMarker(
                    end.toEpochMilli(), episode.finalExitPrice() == null
                        ? episode.averageExitPrice() : episode.finalExitPrice()
                )
            );
        }
        return null;
    }

    private boolean coversPreviewWindow(
        List<TradingJournalRepository.CandleRecord> candles, Instant entry, Instant exit, String timeframe
    ) {
        int entryIndex = -1;
        int exitIndex = -1;
        for (int index = 0; index < candles.size(); index++) {
            if (entryIndex < 0 && contains(candles.get(index), entry)) entryIndex = index;
            if (contains(candles.get(index), exit)) exitIndex = index;
        }
        if (entryIndex < 0 || exitIndex < entryIndex) return false;
        Duration period = previewCandleDuration(timeframe);
        for (int index = entryIndex + 1; index <= exitIndex; index++) {
            if (!Duration.between(candles.get(index - 1).openTime(), candles.get(index).openTime())
                .equals(period)) return false;
        }
        return true;
    }

    private Duration previewCandleDuration(String timeframe) {
        return switch (timeframe) {
            case "5m" -> Duration.ofMinutes(5);
            case "1h" -> Duration.ofHours(1);
            case "4h" -> Duration.ofHours(4);
            case "1d" -> Duration.ofDays(1);
            case "1w" -> Duration.ofDays(7);
            default -> throw new IllegalArgumentException("Unsupported preview timeframe: " + timeframe);
        };
    }

    private Map<String, String> parseMap(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() { });
        } catch (RuntimeException exception) {
            return Map.of();
        }
    }

    private void merge(TreeMap<Instant, MutableDaily> days, List<DailyFinancialRecord> records) {
        for (DailyFinancialRecord record : records) {
            MutableDaily day = days.computeIfAbsent(record.day(), ignored -> new MutableDaily());
            day.realized = day.realized.add(record.realizedPnl());
            day.commission = day.commission.add(record.commission());
            day.funding = day.funding.add(record.fundingFee());
        }
    }

    private BigDecimal sum(
        List<TradingJournalResponses.SummaryPoint> points,
        java.util.function.Function<TradingJournalResponses.SummaryPoint, BigDecimal> mapper
    ) {
        return points.stream().map(mapper).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private String filterHash(Object... filters) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(java.util.Arrays.toString(filters).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private String normalizeOptional(String value) {
        return value == null || value.isBlank() ? null : value.trim().toUpperCase(java.util.Locale.ROOT);
    }

    private String normalizeEnum(String value, List<String> allowed, String parameter) {
        String normalized = normalizeOptional(value);
        if (normalized != null && !allowed.contains(normalized)) invalid("Unsupported " + parameter + ".");
        return normalized;
    }

    private QueryRange validatePageMode(
        Long fromEpochMs,
        Long toEpochMs,
        Integer requestedLimit,
        String cursor,
        int page,
        Integer requestedSize
    ) {
        if (requestedLimit != null || cursor != null) invalid("page mode cannot be combined with limit or cursor.");
        if (page < 1) invalid("page must be at least 1.");
        int size = requestedSize == null ? DEFAULT_PAGE_SIZE : requestedSize;
        if (size < 1 || size > MAX_LIMIT) invalid("size must be between 1 and 100.");
        if ((fromEpochMs == null) != (toEpochMs == null)) invalid("from and to must be provided together.");
        if (fromEpochMs == null) return new QueryRange(null, null);
        Instant from = Instant.ofEpochMilli(fromEpochMs);
        Instant to = Instant.ofEpochMilli(toEpochMs);
        if (!from.isBefore(to)) invalid("from must be before to.");
        if (Duration.between(from, to).compareTo(Duration.ofHours(26)) > 0) {
            invalid("page date range must not exceed 26 hours.");
        }
        return new QueryRange(from, to);
    }

    private long totalPages(long totalItems, int size) {
        return totalItems / size + (totalItems % size == 0 ? 0 : 1);
    }

    private long offset(int page, int size) {
        return (long) (page - 1) * size;
    }

    private TradingJournalResponses.LedgerEvent ledgerEvent(TradingJournalRepository.LedgerEventRecord event) {
        return new TradingJournalResponses.LedgerEvent(
            event.id(), event.transactionId(), event.eventType(), event.incomeType(), event.asset(),
            event.symbol(), event.amount(), event.occurredAtEpochMs(), event.occurredAt()
        );
    }

    private QueryRange validateRange(
        Long fromEpochMs,
        Long toEpochMs,
        Instant cutoff,
        JournalPolicy policy
    ) {
        if (fromEpochMs == null || toEpochMs == null) invalid("from and to are required.");
        Instant from = Instant.ofEpochMilli(fromEpochMs);
        Instant to = Instant.ofEpochMilli(toEpochMs);
        if (!from.isBefore(to)) invalid("from must be before to.");
        Instant maximumTo = from.atZone(ZoneOffset.UTC).plusYears(policy.historyYears()).toInstant();
        if (from.isBefore(cutoff) || to.isAfter(maximumTo)) policyRangeExceeded(policy, cutoff);
        return new QueryRange(from, to);
    }

    private QueryRange validateImportantRange(
        Long fromEpochMs,
        Long toEpochMs,
        Instant cutoff,
        JournalPolicy policy
    ) {
        if (fromEpochMs == null || toEpochMs == null) invalid("from and to are required.");
        Instant from = Instant.ofEpochMilli(fromEpochMs);
        Instant to = Instant.ofEpochMilli(toEpochMs);
        if (!from.isBefore(to)) invalid("from must be before to.");
        Instant maximumTo = from.atZone(ZoneOffset.UTC).plusYears(policy.historyYears()).toInstant();
        if (to.isAfter(maximumTo)) policyRangeExceeded(policy, cutoff);
        return new QueryRange(from, to);
    }

    private QueryRange optionalEpisodeRange(
        Long fromEpochMs,
        Long toEpochMs,
        Instant cutoff,
        JournalPolicy policy,
        Boolean important
    ) {
        if ((fromEpochMs == null) != (toEpochMs == null)) invalid("from and to must be provided together.");
        if (fromEpochMs == null) {
            return Boolean.TRUE.equals(important)
                ? new QueryRange(null, clock.instant().plusMillis(1))
                : new QueryRange(cutoff, clock.instant().plusMillis(1));
        }
        return Boolean.TRUE.equals(important)
            ? validateImportantRange(fromEpochMs, toEpochMs, cutoff, policy)
            : validateRange(fromEpochMs, toEpochMs, cutoff, policy);
    }

    private QueryRange policyPageRange(QueryRange requested, Instant cutoff, JournalPolicy policy) {
        return policyPageRange(requested, cutoff, policy, false);
    }

    private QueryRange policyEpisodePageRange(
        QueryRange requested, Instant cutoff, JournalPolicy policy, Boolean important
    ) {
        if (!Boolean.TRUE.equals(important) && requested.from() != null
            && requested.from().isBefore(cutoff) && requested.to().isAfter(cutoff)) {
            return new QueryRange(cutoff, requested.to());
        }
        return policyPageRange(requested, cutoff, policy, important);
    }

    private QueryRange policyPageRange(
        QueryRange requested,
        Instant cutoff,
        JournalPolicy policy,
        Boolean important
    ) {
        if (Boolean.TRUE.equals(important)) return requested;
        if (requested.from() == null) return new QueryRange(cutoff, clock.instant().plusMillis(1));
        if (requested.from().isBefore(cutoff)) policyRangeExceeded(policy, cutoff);
        return requested;
    }

    private void policyRangeExceeded(JournalPolicy policy, Instant cutoff) {
        throw new TradingJournalApiException(
            HttpStatus.BAD_REQUEST,
            "TRADING_JOURNAL_POLICY_RANGE_EXCEEDED",
            "Requested range exceeds the current trading journal policy.",
            Map.of(
                "journalTier", policy.tier().name(),
                "historyYears", policy.historyYears(),
                "maxFills", policy.maxFills(),
                "maxLedgerEvents", policy.maxLedgerEvents(),
                "earliestAllowedAt", cutoff
            ),
            null
        );
    }

    private String encodeCursor(Cursor cursor) {
        String raw = cursor.version() + ":" + cursor.snapshotMaxId() + ":" + cursor.openedAtEpochMs()
            + ":" + cursor.episodeId() + ":" + cursor.filterHash();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private Cursor decodeCursor(String cursor, String expectedFilterHash) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = raw.split(":", 5);
            Cursor decoded = new Cursor(
                Integer.parseInt(parts[0]), Long.parseLong(parts[1]), Long.parseLong(parts[2]),
                Long.parseLong(parts[3]), parts[4]
            );
            if (decoded.version() != 1 || !decoded.filterHash().equals(expectedFilterHash)) {
                invalid("cursor does not match the current filters.");
            }
            return decoded;
        } catch (RuntimeException exception) {
            if (exception instanceof TradingJournalApiException apiException) throw apiException;
            throw new TradingJournalApiException(HttpStatus.BAD_REQUEST, "TRADING_INVALID_CURSOR",
                "Trading journal cursor is invalid.");
        }
    }

    private void invalid(String message) {
        throw new TradingJournalApiException(HttpStatus.BAD_REQUEST, "TRADING_INVALID_REQUEST", message);
    }

    private ConnectionRecord requireConnectionForRead(long userAccountId) {
        return repository.findConnection(userAccountId).orElseThrow(() ->
            new TradingJournalApiException(HttpStatus.NOT_FOUND, "TRADING_CONNECTION_NOT_FOUND",
                "Binance USD-M connection was not found."));
    }

    private record Cursor(int version, long snapshotMaxId, long openedAtEpochMs, long episodeId,
                          String filterHash) {
    }

    private record QueryRange(Instant from, Instant to) {
    }

    private static final class MutableDaily {
        private BigDecimal realized = BigDecimal.ZERO;
        private BigDecimal commission = BigDecimal.ZERO;
        private BigDecimal funding = BigDecimal.ZERO;
        private BigDecimal deposits = BigDecimal.ZERO;
        private BigDecimal withdrawals = BigDecimal.ZERO;
    }
}
