package wcwdfu.weasel.tradingjournal.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EventDraft;
import wcwdfu.weasel.tradingjournal.domain.TradingFill;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ConnectionRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindowRecord;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceJournalClientException;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.ArchiveStatus;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.Credentials;
import wcwdfu.weasel.tradingjournal.security.TradingCredentialCipher;

@Service
public class TradingJournalSyncService {

    private final TradingJournalRepository repository;
    private final TradingCredentialCipher cipher;
    private final BinanceUsdmUserDataClient client;
    private final PositionEpisodeReconstructor reconstructor;
    private final TaskExecutor executor;
    private final int pollAttempts;
    private final Duration pollInterval;

    public TradingJournalSyncService(
        TradingJournalRepository repository,
        TradingCredentialCipher cipher,
        BinanceUsdmUserDataClient client,
        PositionEpisodeReconstructor reconstructor,
        @Qualifier("tradingJournalTaskExecutor") TaskExecutor executor,
        @Value("${app.trading-journal.archive-poll-attempts:60}") int pollAttempts,
        @Value("${app.trading-journal.archive-poll-interval:10s}") Duration pollInterval
    ) {
        this.repository = repository;
        this.cipher = cipher;
        this.client = client;
        this.reconstructor = reconstructor;
        this.executor = executor;
        this.pollAttempts = pollAttempts;
        this.pollInterval = pollInterval;
    }

    public long connect(long userAccountId, String apiKey, String apiSecret) {
        if (apiKey == null || apiKey.isBlank() || apiSecret == null || apiSecret.isBlank()) {
            throw new TradingJournalApiException(HttpStatus.BAD_REQUEST, "TRADING_INVALID_CREDENTIALS",
                "API key and secret are required.");
        }
        Credentials credentials = new Credentials(apiKey.trim(), apiSecret.trim());
        var encryptedKey = cipher.encrypt(credentials.apiKey());
        var encryptedSecret = cipher.encrypt(credentials.apiSecret());
        try {
            client.validateCredentials(credentials);
        } catch (RuntimeException exception) {
            throw new TradingJournalApiException(HttpStatus.BAD_GATEWAY, "BINANCE_CREDENTIAL_VALIDATION_FAILED",
                "Binance rejected the read-only account connection.", Map.of(), exception);
        }
        return repository.upsertConnection(
            userAccountId, encryptedKey.ciphertext(), encryptedKey.iv(), encryptedSecret.ciphertext(),
            encryptedSecret.iv(), cipher.fingerprint(credentials.apiKey())
        );
    }

    public UUID start(long userAccountId, Instant now) {
        ConnectionRecord connection = requireConnection(userAccountId);
        repository.findActiveJobId(connection.id()).ifPresent(activeId -> {
            throw new TradingJournalApiException(
                HttpStatus.CONFLICT,
                "TRADING_SYNC_ALREADY_RUNNING",
                "A trading journal sync is already running.",
                Map.of("syncId", activeId.toString()),
                null
            );
        });
        boolean initial = connection.lastSyncedAt() == null;
        if (initial) {
            var failedJobId = repository.findLatestFailedInitialJobId(connection.id());
            if (failedJobId.isPresent()) {
                UUID jobId = failedJobId.get();
                List<DownloadWindowRecord> existingWindows = repository.findDownloadWindows(jobId);
                if (!repository.resumeJob(jobId)) {
                    UUID activeId = repository.findActiveJobId(connection.id()).orElse(jobId);
                    throw new TradingJournalApiException(
                        HttpStatus.CONFLICT,
                        "TRADING_SYNC_ALREADY_RUNNING",
                        "A trading journal sync is already running.",
                        Map.of("syncId", activeId.toString()),
                        null
                    );
                }
                executor.execute(() -> run(jobId, connection.id(), existingWindows));
                return jobId;
            }
        }
        Instant from = initial
            ? now.atZone(ZoneOffset.UTC).minus(Period.ofYears(3)).toInstant()
            : connection.lastSyncedAt().minus(Duration.ofMinutes(5));
        UUID jobId = UUID.randomUUID();
        String type = initial ? "INITIAL" : "INCREMENTAL";
        List<DownloadWindow> windows = windows(from, now, initial);
        try {
            repository.createJob(jobId, connection.id(), type, from, now);
        } catch (org.springframework.dao.DataIntegrityViolationException exception) {
            throw new TradingJournalApiException(HttpStatus.CONFLICT, "TRADING_SYNC_ALREADY_RUNNING",
                "A trading journal sync is already running.", Map.of(), exception);
        }
        repository.createDownloadWindows(jobId, windows);
        List<DownloadWindowRecord> executionWindows = windows.stream()
            .map(window -> new DownloadWindowRecord(
                window.kind(), window.from(), window.to(), null, "REQUESTED", 0, null
            ))
            .toList();
        executor.execute(() -> run(jobId, connection.id(), executionWindows));
        return jobId;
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
        return result;
    }

    private void run(UUID jobId, long connectionId, List<DownloadWindowRecord> windows) {
        repository.markJobRunning(jobId);
        try {
            ConnectionRecord connection = repository.findConnectionById(connectionId).orElseThrow();
            Credentials credentials = decrypt(connection);
            for (DownloadWindowRecord window : windows) {
                if ("IMPORTED".equals(window.status())) continue;
                String id = window.downloadId();
                if (!"POLLING".equals(window.status()) || id == null || id.isBlank()) {
                    if ("REQUESTING".equals(window.status()) || "REQUEST_UNCERTAIN".equals(window.status())) {
                        throw new BinanceJournalClientException("BINANCE_ARCHIVE_REQUEST_UNCERTAIN");
                    }
                    repository.updateDownload(jobId, window.kind(), window.from(), null, "REQUESTING");
                    try {
                        id = client.requestArchive(
                            window.kind(), window.from().toEpochMilli(), window.to().toEpochMilli(), credentials
                        );
                    } catch (RuntimeException exception) {
                        repository.updateDownload(jobId, window.kind(), window.from(), null, "REQUEST_UNCERTAIN");
                        throw exception;
                    }
                    repository.updateDownload(jobId, window.kind(), window.from(), id, "POLLING");
                }
                byte[] archive = awaitArchive(window.kind(), id, credentials);
                int fills = 0;
                int ledger = 0;
                if ("TRADE".equals(window.kind())) {
                    fills = repository.saveFills(connectionId, client.parseTradeArchive(archive));
                } else {
                    ledger = repository.saveLedgerEvents(connectionId, client.parseIncomeArchive(archive));
                }
                repository.addImportedCounts(jobId, fills, ledger);
                repository.updateDownload(jobId, window.kind(), window.from(), id, "IMPORTED");
            }
            rebuild(connectionId);
            repository.completeJob(jobId, connectionId);
        } catch (RuntimeException exception) {
            String code = exception instanceof BinanceJournalClientException clientException
                ? clientException.getCode() : "TRADING_SYNC_FAILED";
            repository.failJob(jobId, code);
        }
    }

    private byte[] awaitArchive(String kind, String id, Credentials credentials) {
        for (int attempt = 0; attempt < pollAttempts; attempt++) {
            ArchiveStatus status = client.archiveStatus(kind, id, credentials);
            if (status.ready()) return client.downloadArchive(status.url());
            try {
                Thread.sleep(pollInterval.toMillis());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new BinanceJournalClientException("BINANCE_ARCHIVE_POLL_INTERRUPTED", exception);
            }
        }
        throw new BinanceJournalClientException("BINANCE_ARCHIVE_POLL_TIMEOUT");
    }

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

    private void rebuild(long connectionId) {
        List<TradingFill> fills = repository.findAllFills(connectionId);
        List<EpisodeDraft> episodes = reconstructor.reconstruct(fills);
        Map<Long, TradingFill> fillById = fills.stream()
            .collect(java.util.stream.Collectors.toMap(TradingFill::id, fill -> fill));
        Map<Integer, BigDecimal> funding = allocateFunding(
            episodes, fillById, repository.findFundingEvents(connectionId)
        );
        repository.replaceEpisodes(connectionId, episodes, funding);
    }

    private Map<Integer, BigDecimal> allocateFunding(
        List<EpisodeDraft> episodes,
        Map<Long, TradingFill> fillById,
        List<TradingJournalRepository.LedgerRecord> fundingEvents
    ) {
        Map<Integer, BigDecimal> result = new HashMap<>();
        for (var funding : fundingEvents) {
            List<Integer> active = new ArrayList<>();
            for (int index = 0; index < episodes.size(); index++) {
                EpisodeDraft episode = episodes.get(index);
                boolean within = !funding.occurredAt().isBefore(episode.openedAt())
                    && (episode.closedAt() == null || funding.occurredAt().isBefore(episode.closedAt()));
                if (within && episode.symbol().equals(funding.symbol())) active.add(index);
            }
            if (active.isEmpty()) continue;
            Map<Integer, BigDecimal> quantities = new HashMap<>();
            BigDecimal total = BigDecimal.ZERO;
            for (Integer index : active) {
                BigDecimal quantity = positionAt(episodes.get(index), fillById, funding.occurredAt());
                quantities.put(index, quantity);
                total = total.add(quantity);
            }
            BigDecimal allocated = BigDecimal.ZERO;
            for (int offset = 0; offset < active.size(); offset++) {
                int index = active.get(offset);
                BigDecimal amount = offset == active.size() - 1
                    ? funding.amount().subtract(allocated)
                    : funding.amount().multiply(quantities.get(index)).divide(total, 18, RoundingMode.HALF_UP);
                allocated = allocated.add(amount);
                result.merge(index, amount, BigDecimal::add);
            }
        }
        return result;
    }

    private BigDecimal positionAt(EpisodeDraft episode, Map<Long, TradingFill> fills, Instant time) {
        BigDecimal result = BigDecimal.ZERO;
        for (EventDraft event : episode.events()) {
            TradingFill fill = fills.get(event.fillId());
            if (fill != null && !fill.executedAt().isAfter(time)) result = event.positionQuantityAfter();
        }
        return result;
    }
}
