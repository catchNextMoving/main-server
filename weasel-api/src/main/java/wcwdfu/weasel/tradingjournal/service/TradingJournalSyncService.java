package wcwdfu.weasel.tradingjournal.service;

import java.time.Duration;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.Claim;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.ExecutionStoppedException;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedLedgerEvent;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedWalletTransaction;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ConnectionRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ConnectionCoverageRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindowRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.UnidentifiedConnectionRecord;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceJournalClientException;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUnsafeApiKeyPermissionsException;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.ArchiveStatus;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.Credentials;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.InstantRange;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceWalletUserDataClient;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceSyncRequestCheckpoint;
import wcwdfu.weasel.tradingjournal.security.TradingCredentialCipher;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier;

@Service
public class TradingJournalSyncService {

    private static final Logger log = LoggerFactory.getLogger(TradingJournalSyncService.class);

    private final TradingJournalRepository repository;
    private final TradingCredentialCipher cipher;
    private final BinanceUsdmUserDataClient client;
    private final BinanceWalletUserDataClient walletClient;
    private final TradingJournalPolicyService policyService;
    private final TradingJournalRetentionService retentionService;
    private final TradingJournalExecution execution;
    private final int pollAttempts;
    private final Duration pollInterval;
    private final BinanceSyncRequestCheckpoint checkpoints;

    public TradingJournalSyncService(
        TradingJournalRepository repository,
        TradingCredentialCipher cipher,
        BinanceUsdmUserDataClient client,
        BinanceWalletUserDataClient walletClient,
        TradingJournalPolicyService policyService,
        TradingJournalRetentionService retentionService,
        TradingJournalExecution execution,
        @Value("${app.trading-journal.archive-poll-attempts:60}") int pollAttempts,
        @Value("${app.trading-journal.archive-poll-interval:10s}") Duration pollInterval,
        BinanceSyncRequestCheckpoint checkpoints
    ) {
        this.repository = repository;
        this.cipher = cipher;
        this.client = client;
        this.walletClient = walletClient;
        this.policyService = policyService;
        this.retentionService = retentionService;
        this.execution = execution;
        this.pollAttempts = pollAttempts;
        this.pollInterval = pollInterval;
        this.checkpoints = checkpoints;
    }

    public long connect(long userAccountId, String apiKey, String apiSecret) {
        execution.requireAccepting();
        if (apiKey == null || apiKey.isBlank() || apiSecret == null || apiSecret.isBlank()) {
            throw new TradingJournalApiException(HttpStatus.BAD_REQUEST, "TRADING_INVALID_CREDENTIALS",
                "API key and secret are required.");
        }
        Credentials credentials = new Credentials(apiKey.trim(), apiSecret.trim());
        var encryptedKey = cipher.encrypt(credentials.apiKey());
        var encryptedSecret = cipher.encrypt(credentials.apiSecret());
        validatePermission(credentials);
        String accountAlias;
        try {
            client.validateCredentials(credentials);
            accountAlias = client.accountAlias(credentials);
        } catch (BinanceRateLimitException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new TradingJournalApiException(HttpStatus.BAD_GATEWAY, "BINANCE_CREDENTIAL_VALIDATION_FAILED",
                "Binance rejected the read-only account connection.", Map.of(), exception);
        }
        identifyExistingConnections(userAccountId);
        try {
            return repository.upsertConnection(
                userAccountId, encryptedKey.ciphertext(), encryptedKey.iv(), encryptedSecret.ciphertext(),
                encryptedSecret.iv(), cipher.fingerprint(credentials.apiKey()), accountAlias
            );
        } catch (DuplicateKeyException exception) {
            throw new TradingJournalApiException(HttpStatus.CONFLICT, "TRADING_BINANCE_ACCOUNT_ALREADY_CONNECTED",
                "This Binance account is already connected to another CatchNext account.", Map.of(), exception);
        }
    }

    private void identifyExistingConnections(long userAccountId) {
        for (UnidentifiedConnectionRecord connection :
            repository.findUnidentifiedActiveConnections(userAccountId)) {
            try {
                String apiKey = cipher.decrypt(connection.encryptedApiKey(), connection.apiKeyIv());
                String apiSecret = cipher.decrypt(connection.encryptedSecret(), connection.secretIv());
                String alias = client.accountAlias(new Credentials(apiKey, apiSecret));
                repository.identifyActiveConnection(connection.id(), connection.fingerprint(), alias);
            } catch (BinanceRateLimitException exception) {
                throw exception;
            } catch (RuntimeException exception) {
                throw new TradingJournalApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "TRADING_BINANCE_ACCOUNT_VERIFICATION_UNAVAILABLE",
                    "An existing Binance connection could not be verified. Try again later or contact support.",
                    Map.of(), exception);
            }
        }
    }

    public UUID start(long userAccountId, Instant now) {
        execution.requireAccepting();
        ConnectionRecord connection = requireConnection(userAccountId);
        JournalPolicy policy = policyService.resolve(userAccountId);
        repository.findActiveJobId(connection.id()).ifPresent(activeId -> {
            throw new TradingJournalApiException(
                HttpStatus.CONFLICT,
                "TRADING_SYNC_ALREADY_RUNNING",
                "A trading journal sync is already running.",
                Map.of("syncId", activeId.toString()),
                null
            );
        });
        validatePermission(decrypt(connection));
        boolean historyPending = repository.findHistoryBackfill(connection.id()).isPresent();
        boolean initial = connection.lastSyncedAt() == null && !historyPending;
        ConnectionCoverageRecord coverage = repository.findConnectionCoverage(connection.id());
        Instant cutoff = policyService.cutoff(policy, now);
        boolean upgradeBackfill = !initial && !historyPending
            && policy.tier() == JournalTier.PAID
            && (coverage.coverageFrom() == null || coverage.coverageFrom().isAfter(cutoff))
            && (!JournalTier.PAID.name().equals(coverage.lastSyncedJournalTier())
                || coverage.historyYears() == null || coverage.historyYears() < policy.historyYears());
        boolean fullSync = initial || upgradeBackfill;
        String type = initial ? "INITIAL" : upgradeBackfill ? "BACKFILL" : "INCREMENTAL";
        if (fullSync) {
            var failedJobId = repository.findLatestFailedFullJobId(connection.id(), type);
            if (failedJobId.isPresent()) {
                UUID jobId = failedJobId.get();
                List<DownloadWindowRecord> existingWindows = repository.findDownloadWindows(jobId);
                boolean coversPolicy = existingWindows.stream()
                    .map(DownloadWindowRecord::from)
                    .min(Instant::compareTo)
                    .map(oldest -> !oldest.isAfter(policyService.cutoff(policy, now)))
                    .orElse(false);
                if (coversPolicy) {
                    if (!repository.resumeJob(jobId, now)) {
                        UUID activeId = repository.findActiveJobId(connection.id()).orElse(jobId);
                        throw new TradingJournalApiException(
                            HttpStatus.CONFLICT,
                            "TRADING_SYNC_ALREADY_RUNNING",
                            "A trading journal sync is already running.",
                            Map.of("syncId", activeId.toString()),
                            null
                        );
                    }
                    return jobId;
                }
            }
        }
        Instant recentStart = connection.lastSyncedAt() == null
            ? now.minus(Duration.ofDays(89)) : connection.lastSyncedAt().minus(Duration.ofMinutes(5));
        Instant from = fullSync || recentStart.isBefore(cutoff) ? cutoff : recentStart;
        Instant to = upgradeBackfill && coverage.coverageFrom() != null
            ? coverage.coverageFrom().minusMillis(1) : now;
        UUID jobId = UUID.randomUUID();
        List<DownloadWindow> windows = windows(from, to, fullSync);
        try {
            repository.createQueuedJob(jobId, connection.id(), type, from, to, now, windows);
        } catch (org.springframework.dao.DataIntegrityViolationException exception) {
            throw new TradingJournalApiException(HttpStatus.CONFLICT, "TRADING_SYNC_ALREADY_RUNNING",
                "A trading journal sync is already running.", Map.of(), exception);
        }
        return jobId;
    }

    public UUID retryHistory(long userAccountId, Instant now) {
        execution.requireAccepting();
        ConnectionRecord connection = requireConnection(userAccountId);
        var history = repository.findHistoryBackfill(connection.id()).orElseThrow(() ->
            new TradingJournalApiException(HttpStatus.NOT_FOUND, "TRADING_HISTORY_NOT_PENDING",
                "There is no pending history backfill."));
        if ("WAITING_QUOTA".equals(history.status()) && history.retryAt() != null && now.isBefore(history.retryAt())) {
            throw new TradingJournalApiException(HttpStatus.CONFLICT, "TRADING_HISTORY_NOT_DUE",
                "History backfill will resume after the monthly archive quota resets.",
                Map.of("retryAt", history.retryAt().toString()), null);
        }
        validatePermission(decrypt(connection));
        if (!repository.claimHistoryJob(history.id(), connection.id(), now, true)) {
            throw new TradingJournalApiException(HttpStatus.CONFLICT, "TRADING_SYNC_ALREADY_RUNNING",
                "A trading journal sync is already running.");
        }
        return history.id();
    }

    public ConnectionRecord requireConnection(long userAccountId) {
        ConnectionRecord connection = repository.findConnection(userAccountId).orElseThrow(() ->
            new TradingJournalApiException(HttpStatus.NOT_FOUND, "TRADING_CONNECTION_NOT_FOUND",
                "Binance USD-M connection was not found."));
        if (!"ACTIVE".equals(connection.status())) {
            throw new TradingJournalApiException(HttpStatus.CONFLICT, "TRADING_CONNECTION_NOT_ACTIVE",
                "Binance USD-M connection is not active.");
        }
        return connection;
    }

    List<DownloadWindow> windows(Instant from, Instant to, boolean initial) {
        List<DownloadWindow> result = new ArrayList<>();
        Instant cursor = from;
        do {
            Instant boundary = initial
                ? cursor.atZone(ZoneOffset.UTC).plus(Period.ofYears(1)).toInstant()
                : to;
            Instant end = boundary.isBefore(to) ? boundary.minusMillis(1) : to;
            result.add(new DownloadWindow("TRADE", cursor, end));
            result.add(new DownloadWindow("INCOME", cursor, end));
            cursor = end.plusMillis(1);
        } while (!cursor.isAfter(to));
        cursor = from;
        do {
            Instant boundary = cursor.plus(Duration.ofDays(89));
            Instant end = boundary.isBefore(to) ? boundary.minusMillis(1) : to;
            result.add(new DownloadWindow("DEPOSIT", cursor, end));
            result.add(new DownloadWindow("WITHDRAWAL", cursor, end));
            cursor = end.plusMillis(1);
        } while (!cursor.isAfter(to));
        result.sort(Comparator.comparing(DownloadWindow::to).reversed()
            .thenComparing(DownloadWindow::kind));
        return result;
    }

    void run(Claim job) {
        execution.check();
        checkpoints.inJob(job.id(), () -> runWithCheckpoints(job.id(), job.connectionId(),
            executionWindows(job), policyService.resolve(job.userAccountId()),
            !"INCREMENTAL".equals(job.type()), job.asOf()));
    }

    private List<DownloadWindowRecord> executionWindows(Claim job) {
        List<DownloadWindowRecord> existing = repository.findDownloadWindows(job.id());
        if (!existing.isEmpty()) return existing;
        // Legacy registration could crash between inserting the job and its windows.
        var record = repository.findJob(job.connectionId(), job.id()).orElseThrow();
        var restored = windows(record.from(), record.to(), !"INCREMENTAL".equals(job.type()));
        execution.write(() -> repository.createDownloadWindows(job.id(), restored));
        return repository.findDownloadWindows(job.id());
    }

    private void runWithCheckpoints(UUID jobId, long connectionId, List<DownloadWindowRecord> windows,
                                    JournalPolicy policy, boolean fullSync, Instant syncAt) {
        String stage = "IMPORT";
        try {
            ConnectionRecord connection = repository.findConnectionById(connectionId).orElseThrow();
            if (!"ACTIVE".equals(connection.status())) {
                throw new BinanceJournalClientException("TRADING_CONNECTION_NOT_ACTIVE");
            }
            Credentials credentials = decrypt(connection);
            boolean historyOnly = repository.isHistoryBackfill(jobId);
            walletClient.validateReadOnlyPermission(credentials);
            boolean quotaReached = false;
            Instant archiveRetryAt = null;
            Instant partialCoverageFrom = null;
            for (DownloadWindowRecord window : windows) {
                execution.check();
                if ("IMPORTED".equals(window.status())) continue;
                if ("DEPOSIT".equals(window.kind()) || "WITHDRAWAL".equals(window.kind())) {
                    if (quotaReached && (partialCoverageFrom == null
                        || window.to().isBefore(partialCoverageFrom))) continue;
                    walletClient.validateReadOnlyPermission(credentials);
                    importWalletWindow(jobId, connectionId, window, credentials);
                    continue;
                }
                if (quotaReached) continue;
                walletClient.validateReadOnlyPermission(credentials);
                // The archive API has a small monthly request quota. Recent incremental data
                // is available from paginated REST endpoints instead.
                if (!fullSync && !window.from().isBefore(syncAt.minus(Duration.ofDays(89)))) {
                    updateDownload(jobId, window.kind(), window.from(), null, "REQUESTING");
                    int ledger = 0;
                    if ("INCOME".equals(window.kind())) {
                        ledger = saveLedgerEvents(connectionId,
                            client.income(new InstantRange(window.from(), window.to()), credentials));
                    }
                    // TRADE rows are reconciled below with a wider lookback and symbol discovery.
                    addImportedCounts(jobId, 0, ledger, 0, 0);
                    updateDownload(jobId, window.kind(), window.from(), null, "IMPORTED");
                    continue;
                }
                String id = window.downloadId();
                if (!"POLLING".equals(window.status()) || id == null || id.isBlank()) {
                    if ("REQUESTING".equals(window.status()) || "REQUEST_UNCERTAIN".equals(window.status())) {
                        throw new BinanceJournalClientException("BINANCE_ARCHIVE_REQUEST_UNCERTAIN");
                    }
                    Instant requestedAt = Instant.now();
                    AtomicBoolean submissionRecorded = new AtomicBoolean();
                    try {
                        id = client.requestArchive(
                            window.kind(), window.from().toEpochMilli(), window.to().toEpochMilli(), credentials,
                            () -> {
                                execution.write(() -> {
                                    if (!repository.reserveArchiveRequest(connectionId, window.kind(), requestedAt)) {
                                        throw new ArchiveQuotaReachedException();
                                    }
                                    repository.updateDownload(jobId, window.kind(), window.from(), null, "REQUESTING");
                                    submissionRecorded.set(true);
                                });
                            }
                        );
                    } catch (ArchiveQuotaReachedException exception) {
                        quotaReached = true;
                        archiveRetryAt = nextArchiveMonth(requestedAt);
                        partialCoverageFrom = contiguousImportedArchiveFrom(repository.findCoverageDownloadWindows(jobId));
                        continue;
                    } catch (BinanceRateLimitException exception) {
                        if (submissionRecorded.get()) {
                            if (!exception.isDefinitelyNotExecuted()) {
                                updateDownload(jobId, window.kind(), window.from(), null, "REQUEST_UNCERTAIN");
                                throw new BinanceJournalClientException("BINANCE_ARCHIVE_REQUEST_UNCERTAIN", exception);
                            }
                            releaseRejectedArchiveRequest(connectionId, window.kind(), requestedAt);
                            updateDownload(jobId, window.kind(), window.from(), null, "REQUESTED");
                        }
                        throw exception;
                    } catch (ExecutionStoppedException exception) {
                        throw exception;
                    } catch (RuntimeException exception) {
                        if (submissionRecorded.get()) updateDownload(jobId, window.kind(), window.from(), null, "REQUEST_UNCERTAIN");
                        throw exception;
                    }
                    updateDownload(jobId, window.kind(), window.from(), id, "POLLING");
                }
                byte[] archive = awaitArchive(jobId, window.kind(), id, credentials);
                int fills = 0;
                int ledger = 0;
                if ("TRADE".equals(window.kind())) {
                    fills = saveFills(connectionId, client.parseTradeArchive(archive));
                } else {
                    ledger = saveLedgerEvents(connectionId, client.parseIncomeArchive(archive));
                }
                addImportedCounts(jobId, fills, ledger, 0, 0);
                updateDownload(jobId, window.kind(), window.from(), id, "IMPORTED");
            }
            Instant coverageTo = windows.stream().map(DownloadWindowRecord::to).max(Instant::compareTo)
                .orElse(Instant.now());
            if (connection.lastSyncedAt() != null && connection.lastSyncedAt().isAfter(coverageTo)) {
                coverageTo = connection.lastSyncedAt();
            }
            Instant coverageFrom = windows.stream().map(DownloadWindowRecord::from).min(Instant::compareTo)
                .orElse(coverageTo);
            Instant retentionAt = syncAt;
            if (quotaReached && partialCoverageFrom == null) {
                completePartiallyAndDeferHistory(jobId, connectionId, null, coverageTo, archiveRetryAt);
                return;
            }
            stage = "RECONCILE";
            walletClient.validateReadOnlyPermission(credentials);
            boolean recentGap = !historyOnly && fullSync && coverageTo.isBefore(retentionAt)
                && !coverageTo.isBefore(retentionAt.minus(Duration.ofDays(89)));
            Instant gapFrom = recentGap ? coverageTo.minus(Duration.ofMinutes(5)) : null;
            if (recentGap) {
                int ledger = saveLedgerEvents(connectionId,
                    client.income(new InstantRange(gapFrom, retentionAt), credentials));
                int deposits = saveWalletTransactions(connectionId,
                    walletClient.deposits(gapFrom, retentionAt, credentials));
                int withdrawals = saveWalletTransactions(connectionId,
                    walletClient.withdrawals(gapFrom, retentionAt, credentials));
                addImportedCounts(jobId, 0, ledger, deposits, withdrawals);
            }
            Instant recentFrom = recentGap ? gapFrom : fullSync ? retentionAt.minus(Duration.ofDays(7))
                : coverageFrom.minus(Duration.ofDays(7));
            Instant restCutoff = retentionAt.minus(Duration.ofDays(89));
            if (recentFrom.isBefore(restCutoff)) recentFrom = restCutoff;
            if (recentFrom.isBefore(policyService.cutoff(policy, retentionAt))) {
                recentFrom = policyService.cutoff(policy, retentionAt);
            }
            if (!historyOnly && !recentFrom.isAfter(retentionAt)) {
                Set<String> symbols = new HashSet<>(repository.findTradedSymbols(connectionId));
                InstantRange recent = new InstantRange(recentFrom, retentionAt);
                symbols.addAll(client.tradedSymbols(recent, credentials));
                int recovered = 0;
                for (String symbol : symbols) {
                    walletClient.validateReadOnlyPermission(credentials);
                    recovered += saveFills(connectionId, client.trades(symbol, recent, credentials));
                }
                addImportedCounts(jobId, recovered, 0, 0, 0);
                if (recovered > 0) log.info("Trading journal recent fills reconciled. syncId={} recovered={}",
                    jobId, recovered);
            }
            if (recentGap) coverageTo = retentionAt;
            stage = "REBUILD";
            walletClient.validateReadOnlyPermission(credentials);
            execution.check();
            execution.write(() -> retentionService.applyAndRebuild(connectionId, policy, retentionAt));
            stage = "COMPLETE";
            walletClient.validateReadOnlyPermission(credentials);
            if (quotaReached) {
                completePartiallyAndDeferHistory(jobId, connectionId, partialCoverageFrom, coverageTo, archiveRetryAt);
            } else {
                completeJob(jobId, connectionId, policy.tier().name(), policy.historyYears(),
                    coverageFrom, coverageTo);
            }
        } catch (ExecutionStoppedException exception) {
            throw exception;
        } catch (ArchivePendingException exception) {
            execution.defer(Instant.now().plus(pollInterval));
        } catch (BinanceRateLimitException exception) {
            waitForRateLimit(jobId, exception.getCode(), exception.getRetryAt(), syncAt);
            log.info("Trading journal sync waiting for Binance budget. syncId={} code={} retryAt={}",
                jobId, exception.getCode(), exception.getRetryAt());
        } catch (DataAccessException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            if (execution.isDraining() || Thread.currentThread().isInterrupted()) throw new ExecutionStoppedException();
            String code = exception instanceof BinanceJournalClientException clientException
                ? clientException.getCode() : "TRADING_SYNC_FAILED";
            if ("IMPORT".equals(stage) || "RECONCILE".equals(stage)
                || exception instanceof BinanceJournalClientException) {
                log.error("Trading journal sync failed during {}. syncId={} code={} exceptionType={}",
                    stage, jobId, code, exception.getClass().getName());
            } else {
                log.error("Trading journal sync failed during {}. syncId={} code={}",
                    stage, jobId, code, exception);
            }
            List<String> enabledPermissions = exception instanceof BinanceUnsafeApiKeyPermissionsException unsafe
                ? unsafe.getEnabledPermissions() : List.of();
            failJob(jobId, code, enabledPermissions);
        }
    }

    private void updateDownload(UUID jobId, String kind, Instant from, String id, String status) {
        execution.write(() -> repository.updateDownload(jobId, kind, from, id, status));
    }

    private int saveFills(long connectionId, List<ImportedFill> fills) {
        return execution.write(() -> repository.saveFills(connectionId, fills));
    }

    private int saveLedgerEvents(long connectionId, List<ImportedLedgerEvent> events) {
        return execution.write(() -> repository.saveLedgerEvents(connectionId, events));
    }

    private int saveWalletTransactions(long connectionId, List<ImportedWalletTransaction> transactions) {
        return execution.write(() -> repository.saveWalletTransactions(connectionId, transactions));
    }

    private void addImportedCounts(UUID jobId, int fills, int ledger, int deposits, int withdrawals) {
        execution.write(() -> repository.addImportedCounts(jobId, fills, ledger, deposits, withdrawals));
    }

    private void releaseRejectedArchiveRequest(long connectionId, String kind, Instant at) {
        execution.write(() -> repository.releaseRejectedArchiveRequest(connectionId, kind, at));
    }

    private void completePartiallyAndDeferHistory(UUID jobId, long connectionId, Instant from,
                                                Instant to, Instant retryAt) {
        execution.write(() -> {
            clearCheckpoints(jobId);
            repository.completePartiallyAndDeferHistory(jobId, connectionId, from, to, retryAt);
        });
    }

    private void completeJob(UUID jobId, long connectionId, String tier, int years, Instant from, Instant to) {
        execution.write(() -> {
            clearCheckpoints(jobId);
            repository.completeJob(jobId, connectionId, tier, years, from, to);
        });
    }

    private void waitForRateLimit(UUID jobId, String code, Instant retryAt, Instant asOf) {
        execution.write(() -> repository.waitForRateLimit(jobId, code, retryAt, asOf));
    }

    private void failJob(UUID jobId, String code, List<String> permissions) {
        execution.write(() -> repository.failJob(jobId, code, permissions));
    }

    private static class ArchiveQuotaReachedException extends RuntimeException { }

    static Instant nextArchiveMonth(Instant quotaAttemptAt) {
        return quotaAttemptAt.atZone(ZoneOffset.UTC).withDayOfMonth(1).toLocalDate()
            .plusMonths(1).atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    private void clearCheckpoints(UUID jobId) {
        checkpoints.clear(jobId);
    }

    private Instant contiguousImportedArchiveFrom(List<DownloadWindowRecord> windows) {
        List<DownloadWindowRecord> trades = windows.stream()
            .filter(window -> "TRADE".equals(window.kind()))
            .sorted(Comparator.comparing(DownloadWindowRecord::to).reversed())
            .toList();
        Instant expectedEnd = trades.isEmpty() ? null : trades.getFirst().to();
        Instant coveredFrom = null;
        for (DownloadWindowRecord trade : trades) {
            if (!trade.to().equals(expectedEnd) || !"IMPORTED".equals(trade.status())) break;
            boolean incomeImported = windows.stream().anyMatch(window ->
                "INCOME".equals(window.kind()) && "IMPORTED".equals(window.status())
                    && window.from().equals(trade.from()) && window.to().equals(trade.to()));
            if (!incomeImported) break;
            coveredFrom = trade.from();
            expectedEnd = coveredFrom.minusMillis(1);
        }
        return coveredFrom;
    }

    private void importWalletWindow(
        UUID jobId,
        long connectionId,
        DownloadWindowRecord window,
        Credentials credentials
    ) {
        updateDownload(jobId, window.kind(), window.from(), null, "REQUESTING");
        var transactions = "DEPOSIT".equals(window.kind())
            ? walletClient.deposits(window.from(), window.to(), credentials)
            : walletClient.withdrawals(window.from(), window.to(), credentials);
        int imported = saveWalletTransactions(connectionId, transactions);
        addImportedCounts(
            jobId, 0, 0, "DEPOSIT".equals(window.kind()) ? imported : 0,
            "WITHDRAWAL".equals(window.kind()) ? imported : 0
        );
        updateDownload(jobId, window.kind(), window.from(), null, "IMPORTED");
    }

    private byte[] awaitArchive(UUID jobId, String kind, String id, Credentials credentials) {
        execution.check();
        walletClient.validateReadOnlyPermission(credentials);
        ArchiveStatus status = client.archiveStatus(kind, id, credentials);
        int attempts = execution.write(() -> repository.recordArchivePoll(jobId, kind, id));
        if (status.ready()) return client.downloadArchive(status.url());
        if (attempts >= pollAttempts) throw new BinanceJournalClientException("BINANCE_ARCHIVE_POLL_TIMEOUT");
        throw new ArchivePendingException();
    }

    private static class ArchivePendingException extends RuntimeException { }

    private Credentials decrypt(ConnectionRecord connection) {
        if (connection.encryptedApiKey() == null || connection.encryptedSecret() == null) {
            throw new TradingJournalApiException(HttpStatus.CONFLICT, "TRADING_CREDENTIALS_DESTROYED",
                "Connection credentials have been destroyed.");
        }
        return new Credentials(
            cipher.decrypt(connection.encryptedApiKey(), connection.apiKeyIv()),
            cipher.decrypt(connection.encryptedSecret(), connection.secretIv())
        );
    }

    private TradingJournalApiException unsafePermissions(BinanceUnsafeApiKeyPermissionsException exception) {
        return new TradingJournalApiException(HttpStatus.UNPROCESSABLE_ENTITY, exception.getCode(),
            "Turn off trading, withdrawal, and transfer permissions in Binance, then register or retry this API key.",
            Map.of("enabledPermissions", exception.getEnabledPermissions()), exception);
    }

    private void validatePermission(Credentials credentials) {
        try {
            walletClient.validateReadOnlyPermission(credentials);
        } catch (BinanceUnsafeApiKeyPermissionsException exception) {
            throw unsafePermissions(exception);
        } catch (BinanceJournalClientException exception) {
            throw new TradingJournalApiException(HttpStatus.BAD_GATEWAY, exception.getCode(),
                "Binance API key permissions could not be verified.", Map.of(), exception);
        }
    }

}
