package wcwdfu.weasel.tradingjournal.infra;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EventDraft;
import wcwdfu.weasel.tradingjournal.domain.TradingFill;
import wcwdfu.weasel.tradingjournal.infra.EpisodeSnapshotMatcher.EpisodeMatch;

@Repository
public class TradingJournalRepository {

    private static final Logger log = LoggerFactory.getLogger(TradingJournalRepository.class);

    private static final String EPISODE_SELECT = """
        select e.*, s.symbol,
               episode_stats.average_entry_price,
               episode_stats.average_exit_price,
               episode_stats.initial_entry_price,
               episode_stats.final_exit_price,
               episode_stats.fill_count
        from trading_position_episode e
        join market_symbol s on s.id = e.market_symbol_id
        left join lateral (
            select
                sum(case when pe.event_type in ('INITIAL_ENTRY', 'SCALE_IN')
                         then pe.allocated_quantity * f.price else 0 end)
                    / nullif(sum(case when pe.event_type in ('INITIAL_ENTRY', 'SCALE_IN')
                                      then pe.allocated_quantity else 0 end), 0) average_entry_price,
                sum(case when pe.event_type in ('PARTIAL_EXIT', 'FINAL_EXIT')
                         then pe.allocated_quantity * f.price else 0 end)
                    / nullif(sum(case when pe.event_type in ('PARTIAL_EXIT', 'FINAL_EXIT')
                                      then pe.allocated_quantity else 0 end), 0) average_exit_price,
                (array_agg(f.price order by pe.event_sequence)
                    filter (where pe.event_type = 'INITIAL_ENTRY'))[1] initial_entry_price,
                (array_agg(f.price order by pe.event_sequence desc)
                    filter (where pe.event_type = 'FINAL_EXIT'))[1] final_exit_price,
                count(*) fill_count
            from trading_position_event pe
            join trading_fill f on f.id = pe.fill_id
            where pe.episode_id = e.id
        ) episode_stats on true
        """;

    private final JdbcTemplate jdbc;

    public TradingJournalRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public long upsertConnection(
        long userAccountId,
        byte[] apiKey,
        byte[] apiKeyIv,
        byte[] secret,
        byte[] secretIv,
        String fingerprint,
        String accountAlias
    ) {
        return jdbc.queryForObject("""
            insert into trading_exchange_connection (
                user_account_id, exchange, market_type, encrypted_api_key, api_key_iv,
                encrypted_api_secret, api_secret_iv, encryption_key_version, api_key_fingerprint,
                binance_account_alias, status,
                credentials_destroyed_at, created_at, updated_at
            ) values (?, 'BINANCE', 'USD_M_FUTURES', ?, ?, ?, ?, 'v1', ?, ?, 'ACTIVE', null, current_timestamp, current_timestamp)
            on conflict (user_account_id, exchange, market_type) do update set
                encrypted_api_key = excluded.encrypted_api_key,
                api_key_iv = excluded.api_key_iv,
                encrypted_api_secret = excluded.encrypted_api_secret,
                api_secret_iv = excluded.api_secret_iv,
                encryption_key_version = excluded.encryption_key_version,
                api_key_fingerprint = excluded.api_key_fingerprint,
                binance_account_alias = excluded.binance_account_alias,
                status = 'ACTIVE',
                credentials_destroyed_at = null,
                updated_at = current_timestamp
            returning id
            """, Long.class, userAccountId, apiKey, apiKeyIv, secret, secretIv, fingerprint, accountAlias);
    }

    public List<UnidentifiedConnectionRecord> findUnidentifiedActiveConnections(long exceptUserAccountId) {
        return jdbc.query("""
            select id, api_key_fingerprint, encrypted_api_key, api_key_iv,
                   encrypted_api_secret, api_secret_iv
            from trading_exchange_connection
            where exchange = 'BINANCE' and market_type = 'USD_M_FUTURES'
              and status = 'ACTIVE' and binance_account_alias is null
              and user_account_id <> ?
            """, (rs, row) -> new UnidentifiedConnectionRecord(
                rs.getLong("id"), rs.getString("api_key_fingerprint"),
                rs.getBytes("encrypted_api_key"), rs.getBytes("api_key_iv"),
                rs.getBytes("encrypted_api_secret"), rs.getBytes("api_secret_iv")
            ), exceptUserAccountId);
    }

    public void identifyActiveConnection(long connectionId, String fingerprint, String accountAlias) {
        jdbc.update("""
            update trading_exchange_connection set binance_account_alias = ?, updated_at = current_timestamp
            where id = ? and api_key_fingerprint = ? and status = 'ACTIVE'
              and binance_account_alias is null
            """, accountAlias, connectionId, fingerprint);
    }

    public Optional<ConnectionRecord> findConnection(long userAccountId) {
        List<ConnectionRecord> results = jdbc.query("""
            select id, encrypted_api_key, api_key_iv, encrypted_api_secret, api_secret_iv,
                   api_key_fingerprint, status, last_synced_at, created_at
            from trading_exchange_connection
            where user_account_id = ? and exchange = 'BINANCE' and market_type = 'USD_M_FUTURES'
            """, (rs, row) -> connection(rs), userAccountId);
        return results.stream().findFirst();
    }

    public Optional<ConnectionRecord> findConnectionById(long connectionId) {
        List<ConnectionRecord> results = jdbc.query("""
            select id, encrypted_api_key, api_key_iv, encrypted_api_secret, api_secret_iv,
                   api_key_fingerprint, status, last_synced_at, created_at
            from trading_exchange_connection where id = ?
            """, (rs, row) -> connection(rs), connectionId);
        return results.stream().findFirst();
    }

    public Optional<String> findUserRole(long userAccountId) {
        List<String> roles = jdbc.query(
            "select role from user_account where id = ?",
            (rs, row) -> rs.getString("role"),
            userAccountId
        );
        return roles.stream().findFirst();
    }

    public Optional<JournalEntitlementRecord> findJournalEntitlement(long userAccountId) {
        return jdbc.query("""
            select user_account_id, tier, valid_from, valid_until, source,
                   updated_by_user_account_id, created_at, updated_at
            from trading_journal_entitlement where user_account_id = ?
            """, this::journalEntitlement, userAccountId).stream().findFirst();
    }

    public List<JournalEntitlementRecord> findJournalEntitlements(Collection<Long> userAccountIds) {
        if (userAccountIds.isEmpty()) return List.of();
        return new NamedParameterJdbcTemplate(jdbc).query("""
            select user_account_id, tier, valid_from, valid_until, source,
                   updated_by_user_account_id, created_at, updated_at
            from trading_journal_entitlement where user_account_id in (:userIds)
            """, Map.of("userIds", userAccountIds), this::journalEntitlement);
    }

    private JournalEntitlementRecord journalEntitlement(ResultSet rs, int row) throws SQLException {
        return new JournalEntitlementRecord(
            rs.getLong("user_account_id"), rs.getString("tier"), instant(rs, "valid_from"),
            nullableInstant(rs, "valid_until"), rs.getString("source"),
            rs.getLong("updated_by_user_account_id"), instant(rs, "created_at"),
            instant(rs, "updated_at")
        );
    }

    public JournalEntitlementRecord upsertJournalEntitlement(
        long userAccountId,
        String tier,
        Instant validFrom,
        Instant validUntil,
        String source,
        long actorUserAccountId
    ) {
        jdbc.update("""
            insert into trading_journal_entitlement (
                user_account_id, tier, valid_from, valid_until, source,
                updated_by_user_account_id, created_at, updated_at
            ) values (?, ?, ?, ?, ?, ?, current_timestamp, current_timestamp)
            on conflict (user_account_id) do update set
                tier = excluded.tier,
                valid_from = excluded.valid_from,
                valid_until = excluded.valid_until,
                source = excluded.source,
                updated_by_user_account_id = excluded.updated_by_user_account_id,
                updated_at = current_timestamp
            """, userAccountId, tier, Timestamp.from(validFrom),
            validUntil == null ? null : Timestamp.from(validUntil), source, actorUserAccountId);
        return findJournalEntitlement(userAccountId).orElseThrow();
    }

    public void disableConnection(long userAccountId) {
        jdbc.update("""
            delete from trading_sync_http_checkpoint h using trading_sync_job j, trading_exchange_connection c
            where h.sync_job_id = j.id and j.connection_id = c.id and c.user_account_id = ?
            """, userAccountId);
        jdbc.update("""
            update trading_exchange_connection set encrypted_api_key = null, api_key_iv = null,
                encrypted_api_secret = null, api_secret_iv = null, encryption_key_version = null,
                binance_account_alias = null,
                status = 'DISABLED', credentials_destroyed_at = current_timestamp, updated_at = current_timestamp
            where user_account_id = ? and exchange = 'BINANCE' and market_type = 'USD_M_FUTURES'
            """, userAccountId);
    }

    @Transactional
    public void createJob(UUID id, long connectionId, String type, Instant from, Instant to) {
        lockConnection(connectionId);
        jdbc.update("""
            insert into trading_sync_job (
                id, connection_id, sync_type, status, requested_from, requested_to, created_at
            ) values (?, ?, ?, 'QUEUED', ?, ?, current_timestamp)
            """, id, connectionId, type, Timestamp.from(from), Timestamp.from(to));
    }

    public void createDownloadWindows(UUID jobId, List<DownloadWindow> windows) {
        jdbc.batchUpdate("""
            insert into trading_async_download_window (
                sync_job_id, download_kind, range_start, range_end, status, created_at, updated_at
            ) values (?, ?, ?, ?, 'REQUESTED', current_timestamp, current_timestamp)
            on conflict (sync_job_id, download_kind, range_start, range_end) do nothing
            """, windows, windows.size(), (ps, window) -> {
                ps.setObject(1, jobId);
                ps.setString(2, window.kind());
                ps.setTimestamp(3, Timestamp.from(window.from()));
                ps.setTimestamp(4, Timestamp.from(window.to()));
            });
    }

    public Optional<SyncJobRecord> findJob(long connectionId, UUID jobId) {
        List<SyncJobRecord> results = jdbc.query("""
            select id, sync_type, status, requested_from, requested_to, imported_fill_count,
                   imported_ledger_count, imported_deposit_count, imported_withdrawal_count,
                   error_code, error_permission_types, created_at, started_at, completed_at
            from trading_sync_job where connection_id = ? and id = ?
            """, (rs, row) -> new SyncJobRecord(
                rs.getObject("id", UUID.class), rs.getString("sync_type"), rs.getString("status"),
                instant(rs, "requested_from"), instant(rs, "requested_to"),
                rs.getInt("imported_fill_count"), rs.getInt("imported_ledger_count"),
                rs.getInt("imported_deposit_count"), rs.getInt("imported_withdrawal_count"),
                rs.getString("error_code"), permissionTypes(rs.getString("error_permission_types")),
                instant(rs, "created_at"), nullableInstant(rs, "started_at"),
                nullableInstant(rs, "completed_at")
            ), connectionId, jobId);
        return results.stream().findFirst();
    }

    public Optional<UUID> findActiveJobId(long connectionId) {
        List<UUID> ids = jdbc.query("""
            select id from trading_sync_job
            where connection_id = ? and status in ('QUEUED', 'RUNNING', 'WAITING_RATE_LIMIT')
            order by created_at desc limit 1
            """, (rs, row) -> rs.getObject(1, UUID.class), connectionId);
        return ids.stream().findFirst();
    }

    public Optional<UUID> findLatestFailedFullJobId(long connectionId, String syncType) {
        List<UUID> ids = jdbc.query("""
            select id from trading_sync_job
            where connection_id = ? and sync_type = ? and status = 'FAILED'
            order by created_at desc limit 1
            """, (rs, row) -> rs.getObject(1, UUID.class), connectionId, syncType);
        return ids.stream().findFirst();
    }

    public Optional<UUID> findWaitingFullJobId(long connectionId) {
        List<UUID> ids = jdbc.query("""
            select id from trading_sync_job
            where connection_id = ? and sync_type in ('INITIAL', 'BACKFILL')
              and status = 'WAITING_QUOTA'
            order by created_at desc limit 1
            """, (rs, row) -> rs.getObject(1, UUID.class), connectionId);
        return ids.stream().findFirst();
    }

    public Optional<UUID> findLastForegroundJobId(long connectionId) {
        return jdbc.query("""
            select id from trading_sync_job where connection_id = ? and history_parent_job_id is null
            order by created_at desc, id desc limit 1
            """, (rs, row) -> rs.getObject(1, UUID.class), connectionId).stream().findFirst();
    }

    public Optional<HistoryBackfillRecord> findHistoryBackfill(long connectionId) {
        return jdbc.query("""
            select j.id, j.status,
                case when j.status = 'WAITING_RATE_LIMIT' then j.rate_limit_retry_at
                     when j.status = 'WAITING_QUOTA' then j.archive_retry_at end retry_at,
                (select count(*) from trading_async_download_window w
                 where w.sync_job_id = j.id and w.status <> 'IMPORTED') remaining_windows
            from trading_sync_job j where j.connection_id = ? and j.history_parent_job_id is not null
                and j.status in ('WAITING_QUOTA', 'QUEUED', 'RUNNING', 'WAITING_RATE_LIMIT', 'FAILED')
            order by j.created_at desc, j.id desc limit 1
            """, (rs, row) -> new HistoryBackfillRecord(rs.getObject("id", UUID.class),
                rs.getString("status"), rs.getInt("remaining_windows"), nullableInstant(rs, "retry_at")),
            connectionId).stream().findFirst();
    }

    public boolean isHistoryBackfill(UUID jobId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "select history_parent_job_id is not null from trading_sync_job where id = ?", Boolean.class, jobId));
    }

    public Optional<Instant> findArchiveRetryAt(UUID jobId) {
        return jdbc.query("select archive_retry_at from trading_sync_job where id = ?",
            (rs, row) -> nullableInstant(rs, "archive_retry_at"), jobId).stream()
            .filter(java.util.Objects::nonNull).findFirst();
    }

    public List<HistoryResumeJob> findDueHistoryJobs(int limit) {
        return jdbc.query("""
            select j.id, j.connection_id, c.user_account_id from trading_sync_job j
            join trading_exchange_connection c on c.id = j.connection_id
            where j.status = 'WAITING_QUOTA' and j.archive_retry_at <= current_timestamp
                and c.status = 'ACTIVE'
                and not exists (select 1 from trading_sync_job active where active.connection_id = c.id
                                and active.status in ('QUEUED', 'RUNNING', 'WAITING_RATE_LIMIT'))
            order by j.archive_retry_at, j.created_at limit ?
            """, (rs, row) -> new HistoryResumeJob(rs.getObject("id", UUID.class),
                rs.getLong("connection_id"), rs.getLong("user_account_id")), limit);
    }

    @Transactional
    public boolean claimHistoryJob(UUID jobId, long connectionId, Instant now, boolean retryFailed) {
        if (!"ACTIVE".equals(lockConnection(connectionId)) || findActiveJobId(connectionId).isPresent()) return false;
        return jdbc.update("""
            update trading_sync_job set status = 'QUEUED', completed_at = null,
                error_code = null, error_permission_types = null, rate_limit_retry_at = null
            where id = ? and connection_id = ? and history_parent_job_id is not null
                and ((status = 'WAITING_QUOTA' and archive_retry_at <= ?) or (status = 'FAILED' and ?))
            """, jobId, connectionId, Timestamp.from(now), retryFailed) == 1;
    }

    public record HistoryBackfillRecord(UUID id, String status, int remainingWindows, Instant retryAt) { }
    public record HistoryResumeJob(UUID id, long connectionId, long userAccountId) { }

    public List<DownloadWindowRecord> findDownloadWindows(UUID jobId) {
        return jdbc.query("""
            select download_kind, range_start, range_end, download_id, status, attempt_count, last_error_code
            from trading_async_download_window
            where sync_job_id = ? order by range_end desc, download_kind
            """, (rs, row) -> new DownloadWindowRecord(
                rs.getString("download_kind"), instant(rs, "range_start"), instant(rs, "range_end"),
                rs.getString("download_id"), rs.getString("status"), rs.getInt("attempt_count"),
                rs.getString("last_error_code")
            ), jobId);
    }

    public boolean resumeJob(UUID jobId) {
        return jdbc.update("""
            update trading_sync_job set status = 'QUEUED', error_code = null,
                error_permission_types = null, completed_at = null
            where id = ? and status in ('FAILED', 'WAITING_QUOTA')
            """, jobId) == 1;
    }

    public void markJobRunning(UUID jobId) {
        jdbc.update("""
            update trading_sync_job set status = 'RUNNING', error_code = null, error_permission_types = null,
                started_at = current_timestamp, completed_at = null where id = ?
            """, jobId);
    }

    public void waitForRateLimit(UUID jobId, String code, Instant retryAt, Instant asOf) {
        jdbc.update("""
            update trading_sync_job set status = 'WAITING_RATE_LIMIT', error_code = ?,
                rate_limit_retry_at = ?, rate_limit_as_of = coalesce(?, rate_limit_as_of, requested_to),
                completed_at = null where id = ? and status in ('QUEUED', 'RUNNING')
            """, code, Timestamp.from(retryAt), Timestamp.from(asOf), jobId);
    }

    public Optional<Instant> findRateLimitRetryAt(UUID jobId) {
        return jdbc.query("select rate_limit_retry_at from trading_sync_job where id = ?",
            (rs, row) -> nullableInstant(rs, "rate_limit_retry_at"), jobId).stream()
            .filter(java.util.Objects::nonNull).findFirst();
    }

    public List<RateLimitResumeJob> findDueRateLimitWaits(int limit) {
        return jdbc.query("""
            select j.id, j.connection_id, j.sync_type, c.user_account_id,
                coalesce(j.rate_limit_as_of, j.requested_to) as as_of from trading_sync_job j
            join trading_exchange_connection c on c.id = j.connection_id
            where j.status = 'WAITING_RATE_LIMIT' and j.rate_limit_retry_at <= current_timestamp
            order by j.rate_limit_retry_at, j.created_at limit ?
            """, (rs, row) -> new RateLimitResumeJob(rs.getObject("id", UUID.class),
                rs.getLong("connection_id"), rs.getLong("user_account_id"), rs.getString("sync_type"),
                instant(rs, "as_of")), limit);
    }

    // Claim only when the worker starts, not when queued in a JVM that may shut down.
    public boolean claimRateLimitWait(UUID jobId) {
        return jdbc.update("""
            update trading_sync_job set status = 'RUNNING', rate_limit_retry_at = null
            where id = ? and status = 'WAITING_RATE_LIMIT' and rate_limit_retry_at <= current_timestamp
            """, jobId) == 1;
    }

    public record RateLimitResumeJob(UUID id, long connectionId, long userAccountId, String type, Instant asOf) { }

    public void updateDownload(UUID jobId, String kind, Instant from, String downloadId, String status) {
        jdbc.update("""
            update trading_async_download_window set download_id = coalesce(?, download_id), status = ?,
                attempt_count = attempt_count + 1, updated_at = current_timestamp
            where sync_job_id = ? and download_kind = ? and range_start = ?
            """, downloadId, status, jobId, kind, Timestamp.from(from));
    }

    public void addImportedCounts(UUID jobId, int fills, int ledger, int deposits, int withdrawals) {
        jdbc.update("""
            update trading_sync_job set imported_fill_count = imported_fill_count + ?,
                imported_ledger_count = imported_ledger_count + ?,
                imported_deposit_count = imported_deposit_count + ?,
                imported_withdrawal_count = imported_withdrawal_count + ? where id = ?
            """, fills, ledger, deposits, withdrawals, jobId);
    }

    public boolean reserveArchiveRequest(long connectionId, String kind, Instant now) {
        Instant monthStart = now.atZone(ZoneOffset.UTC).withDayOfMonth(1).toLocalDate()
            .atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant nextMonth = monthStart.atZone(ZoneOffset.UTC).plusMonths(1).toInstant();
        return jdbc.update("""
            insert into trading_archive_request_usage (connection_id, request_kind, requested_at)
            select ?, ?, ? where (
                select count(*) from trading_archive_request_usage
                where connection_id = ? and request_kind = ? and requested_at >= ? and requested_at < ?
            ) < 5
            """, connectionId, kind, Timestamp.from(now), connectionId, kind,
            Timestamp.from(monthStart), Timestamp.from(nextMonth)) == 1;
    }

    public void releaseRejectedArchiveRequest(long connectionId, String kind, Instant requestedAt) {
        jdbc.update("""
            delete from trading_archive_request_usage where connection_id = ? and request_kind = ?
                and requested_at = ?
            """, connectionId, kind, Timestamp.from(requestedAt));
    }

    public void completeJob(
        UUID jobId,
        long connectionId,
        String journalTier,
        int historyYears,
        Instant coverageFrom,
        Instant coverageTo
    ) {
        jdbc.update("""
            update trading_sync_job set status = 'COMPLETED', error_code = null,
                error_permission_types = null,
                completed_at = current_timestamp where id = ?
            """, jobId);
        jdbc.update("""
            update trading_exchange_connection set last_synced_at = case
                    when last_synced_at is null or ? > last_synced_at then ?
                    else last_synced_at end,
                last_synced_journal_tier = ?,
                last_synced_history_years = ?,
                journal_coverage_from = case
                    when journal_coverage_from is null or ? < journal_coverage_from then ?
                    else journal_coverage_from end,
                journal_coverage_to = case
                    when journal_coverage_to is null or ? > journal_coverage_to then ?
                    else journal_coverage_to end,
                updated_at = current_timestamp where id = ?
            """, Timestamp.from(coverageTo), Timestamp.from(coverageTo), journalTier, historyYears,
            Timestamp.from(coverageFrom), Timestamp.from(coverageFrom),
            Timestamp.from(coverageTo), Timestamp.from(coverageTo), connectionId);
    }

    public ConnectionCoverageRecord findConnectionCoverage(long connectionId) {
        return jdbc.queryForObject("""
            select last_synced_journal_tier, last_synced_history_years,
                   journal_coverage_from, journal_coverage_to
            from trading_exchange_connection where id = ?
            """, (rs, row) -> new ConnectionCoverageRecord(
                rs.getString("last_synced_journal_tier"),
                nullableInstant(rs, "journal_coverage_from"),
                nullableInstant(rs, "journal_coverage_to"),
                (Integer) rs.getObject("last_synced_history_years")
            ), connectionId);
    }

    public void failJob(UUID jobId, String code, List<String> enabledPermissions) {
        jdbc.update("""
            update trading_sync_job set status = 'FAILED', error_code = ?, error_permission_types = ?,
                completed_at = current_timestamp where id = ?
            """, code, enabledPermissions.isEmpty() ? null : String.join(",", enabledPermissions), jobId);
    }

    private List<String> permissionTypes(String value) {
        return value == null || value.isBlank() ? List.of() : List.of(value.split(","));
    }

    public Optional<Long> resolveMarketSymbolId(String symbol) {
        List<Long> ids = jdbc.query("""
            select id from market_symbol
            where exchange = 'BINANCE' and market_type = 'USD_M_FUTURES' and symbol = ?
            """, (rs, row) -> rs.getLong(1), symbol);
        return ids.stream().findFirst();
    }

    public int saveFills(long connectionId, List<ImportedFill> fills) {
        int imported = 0;
        Map<String, Integer> skippedBySymbol = new HashMap<>();
        for (ImportedFill fill : fills) {
            Optional<Long> symbolId = resolveMarketSymbolId(fill.symbol());
            if (symbolId.isEmpty()) {
                skippedBySymbol.merge(fill.symbol(), 1, Integer::sum);
                continue;
            }
            imported += jdbc.update("""
                insert into trading_fill (
                    connection_id, market_symbol_id, exchange_trade_id, exchange_order_id,
                    executed_at_epoch_ms, executed_at, side, position_side, price, quantity,
                    quote_quantity, commission, commission_asset, realized_pnl, maker, created_at
                ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, current_timestamp)
                on conflict (connection_id, market_symbol_id, exchange_trade_id) do nothing
                """, connectionId, symbolId.get(), fill.tradeId(), fill.orderId(), fill.executedAtEpochMs(),
                Timestamp.from(Instant.ofEpochMilli(fill.executedAtEpochMs())), fill.side(), fill.positionSide(),
                fill.price(), fill.quantity(), fill.quoteQuantity(), fill.commission(), fill.commissionAsset(),
                fill.realizedPnl(), fill.maker());
        }
        skippedBySymbol.forEach((symbol, count) -> log.warn(
            "Trading journal fills skipped for unregistered market symbol: connectionId={}, symbol={}, skippedRows={}",
            connectionId, logSafeSymbol(symbol), count
        ));
        return imported;
    }

    public List<String> findTradedSymbols(long connectionId) {
        return jdbc.query("""
            select distinct s.symbol from trading_fill f
            join market_symbol s on s.id = f.market_symbol_id
            where f.connection_id = ?
            """, (rs, row) -> rs.getString(1), connectionId);
    }

    private static String logSafeSymbol(String symbol) {
        String safe = String.valueOf(symbol).replaceAll("[^A-Za-z0-9._-]", "_");
        return safe.length() <= 64 ? safe : safe.substring(0, 64);
    }

    public int saveLedgerEvents(long connectionId, List<ImportedLedgerEvent> events) {
        int imported = 0;
        for (ImportedLedgerEvent event : events) {
            String type = switch (event.incomeType()) {
                case "FUNDING_FEE" -> "FUNDING_FEE";
                case "TRANSFER" -> "FUTURES_WALLET_TRANSFER";
                default -> "OTHER";
            };
            imported += jdbc.update("""
                insert into trading_ledger_event (
                    connection_id, exchange_transaction_id, event_type, income_type, asset, symbol,
                    amount, occurred_at_epoch_ms, occurred_at, created_at
                ) values (?, ?, ?, ?, ?, nullif(?, ''), ?, ?, ?, current_timestamp)
                on conflict (connection_id, exchange_transaction_id, income_type, asset) do nothing
                """, connectionId, event.transactionId(), type, event.incomeType(), event.asset(), event.symbol(),
                event.amount(), event.occurredAtEpochMs(), Timestamp.from(Instant.ofEpochMilli(event.occurredAtEpochMs())));
        }
        return imported;
    }

    public int saveWalletTransactions(long connectionId, List<ImportedWalletTransaction> events) {
        int imported = 0;
        for (ImportedWalletTransaction event : events) {
            int inserted = jdbc.update("""
                insert into trading_wallet_transaction (
                    connection_id, direction, exchange_record_id, asset, amount, withdrawal_fee,
                    network, status_original, status_normalized, tx_id, occurred_at, completed_at,
                    created_at, updated_at
                ) values (?, ?, ?, ?, ?, ?, nullif(?, ''), ?, ?, nullif(?, ''), ?, ?,
                    current_timestamp, current_timestamp)
                on conflict (connection_id, direction, exchange_record_id) do nothing
                """, connectionId, event.direction(), event.recordId(), event.asset(), event.amount(),
                event.withdrawalFee(), event.network(), event.statusOriginal(), event.statusNormalized(),
                event.txId(), Timestamp.from(event.occurredAt()),
                event.completedAt() == null ? null : Timestamp.from(event.completedAt()));
            imported += inserted;
            if (inserted == 0) {
                jdbc.update("""
                    update trading_wallet_transaction set asset = ?, amount = ?, withdrawal_fee = ?,
                        network = nullif(?, ''), status_original = ?, status_normalized = ?,
                        tx_id = nullif(?, ''), occurred_at = ?, completed_at = ?, updated_at = current_timestamp
                    where connection_id = ? and direction = ? and exchange_record_id = ?
                    """, event.asset(), event.amount(), event.withdrawalFee(), event.network(),
                    event.statusOriginal(), event.statusNormalized(), event.txId(),
                    Timestamp.from(event.occurredAt()),
                    event.completedAt() == null ? null : Timestamp.from(event.completedAt()),
                    connectionId, event.direction(), event.recordId());
            }
        }
        return imported;
    }

    public long countWalletTransactions(
        long connectionId,
        Instant from,
        Instant to,
        String direction
    ) {
        StringBuilder sql = new StringBuilder(
            "select count(*) from trading_wallet_transaction where connection_id = ?"
        );
        List<Object> args = new ArrayList<>(List.of(connectionId));
        appendWalletFilters(sql, args, from, to, direction);
        Long count = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return count == null ? 0L : count;
    }

    public List<WalletTransactionRecord> findWalletTransactionPage(
        long connectionId,
        Instant from,
        Instant to,
        String direction,
        int limit,
        long offset
    ) {
        StringBuilder sql = new StringBuilder(
            "select * from trading_wallet_transaction where connection_id = ?"
        );
        List<Object> args = new ArrayList<>(List.of(connectionId));
        appendWalletFilters(sql, args, from, to, direction);
        sql.append(" order by occurred_at desc, id desc limit ? offset ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), (rs, row) -> new WalletTransactionRecord(
            rs.getLong("id"), rs.getString("direction"), rs.getString("exchange_record_id"),
            rs.getString("asset"), rs.getBigDecimal("amount"), rs.getBigDecimal("withdrawal_fee"),
            rs.getString("network"), rs.getString("status_original"), rs.getString("status_normalized"),
            rs.getString("tx_id"), instant(rs, "occurred_at"), nullableInstant(rs, "completed_at")
        ), args.toArray());
    }

    private void appendWalletFilters(
        StringBuilder sql,
        List<Object> args,
        Instant from,
        Instant to,
        String direction
    ) {
        if (from != null) {
            sql.append(" and occurred_at >= ? and occurred_at < ?");
            args.add(Timestamp.from(from));
            args.add(Timestamp.from(to));
        }
        if (direction != null) {
            sql.append(" and direction = ?");
            args.add(direction);
        }
    }

    public List<TradingFill> findAllFills(long connectionId) {
        return jdbc.query("""
            select f.*, s.symbol from trading_fill f join market_symbol s on s.id = f.market_symbol_id
            where f.connection_id = ? order by f.executed_at, f.exchange_trade_id
            """, (rs, row) -> new TradingFill(
                rs.getLong("id"), rs.getLong("market_symbol_id"), rs.getString("symbol"),
                rs.getLong("exchange_trade_id"), rs.getLong("exchange_order_id"),
                rs.getLong("executed_at_epoch_ms"), instant(rs, "executed_at"), rs.getString("side"),
                rs.getString("position_side"), rs.getBigDecimal("price"), rs.getBigDecimal("quantity"),
                rs.getBigDecimal("quote_quantity"), rs.getBigDecimal("commission"),
                rs.getString("commission_asset"), rs.getBigDecimal("realized_pnl"), rs.getBoolean("maker")
            ), connectionId);
    }

    public List<EpisodeSnapshot> findEpisodeSnapshots(long connectionId) {
        List<EpisodeSnapshotBase> bases = jdbc.query("""
            select id, market_symbol_id, opening_fill_id, position_key, direction,
                   memo, important, hidden
            from trading_position_episode
            where connection_id = ?
            order by opened_at, id
            """, (rs, row) -> new EpisodeSnapshotBase(
                rs.getLong("id"), rs.getLong("market_symbol_id"), rs.getLong("opening_fill_id"),
                rs.getString("position_key"), rs.getString("direction"), rs.getString("memo"),
                rs.getBoolean("important"), rs.getBoolean("hidden")
            ), connectionId);
        Map<Long, Set<Long>> fillIds = new HashMap<>();
        jdbc.query("""
            select pe.episode_id, pe.fill_id
            from trading_position_event pe
            join trading_position_episode e on e.id = pe.episode_id
            where e.connection_id = ?
            order by pe.episode_id, pe.event_sequence
            """, rs -> {
                fillIds.computeIfAbsent(rs.getLong("episode_id"), ignored -> new LinkedHashSet<>())
                    .add(rs.getLong("fill_id"));
            }, connectionId);
        return bases.stream().map(base -> new EpisodeSnapshot(
            base.id(), base.marketSymbolId(), base.openingFillId(), base.positionKey(), base.direction(),
            base.memo(), base.important(), base.hidden(),
            Set.copyOf(fillIds.getOrDefault(base.id(), Set.of()))
        )).toList();
    }

    public void pruneFillsTo(long connectionId, List<Long> retainedFillIds) {
        jdbc.execute("""
            create temporary table trading_retained_fill_id (
                id bigint primary key
            ) on commit drop
            """);
        if (!retainedFillIds.isEmpty()) {
            jdbc.batchUpdate(
                "insert into trading_retained_fill_id (id) values (?)",
                retainedFillIds,
                retainedFillIds.size(),
                (statement, id) -> statement.setLong(1, id)
            );
        }
        jdbc.update("""
            delete from trading_position_episode e
            where e.connection_id = ? and exists (
                select 1 from trading_position_event pe
                where pe.episode_id = e.id
                  and not exists (select 1 from trading_retained_fill_id r where r.id = pe.fill_id)
            )
            """, connectionId);
        jdbc.update("""
            delete from trading_fill f where f.connection_id = ?
              and not exists (select 1 from trading_retained_fill_id r where r.id = f.id)
            """, connectionId);
    }

    @Transactional
    public void pruneFinancialEvents(
        long connectionId,
        Instant cutoff,
        int maximumEvents,
        List<Long> retainedLedgerEventIds
    ) {
        jdbc.execute("""
            create temporary table trading_retained_ledger_event_id (
                id bigint primary key
            ) on commit drop
            """);
        if (!retainedLedgerEventIds.isEmpty()) {
            jdbc.batchUpdate(
                "insert into trading_retained_ledger_event_id (id) values (?)",
                retainedLedgerEventIds,
                retainedLedgerEventIds.size(),
                (statement, id) -> statement.setLong(1, id)
            );
        }
        jdbc.update("""
            delete from trading_ledger_event le
            where le.connection_id = ? and le.occurred_at < ?
              and not exists (
                  select 1 from trading_retained_ledger_event_id retained where retained.id = le.id
              )
            """, connectionId, Timestamp.from(cutoff));
        jdbc.update(
            "delete from trading_wallet_transaction where connection_id = ? and occurred_at < ?",
            connectionId, Timestamp.from(cutoff)
        );
        List<FinancialBoundary> boundary = jdbc.query("""
            select occurred_at, source_order, source_id from (
                select occurred_at, 0 source_order, id source_id
                from trading_ledger_event le where connection_id = ?
                  and not exists (
                      select 1 from trading_retained_ledger_event_id retained where retained.id = le.id
                  )
                union all
                select occurred_at, 1 source_order, id source_id
                from trading_wallet_transaction where connection_id = ?
            ) financial_event
            order by occurred_at desc, source_order desc, source_id desc
            offset ? limit 1
            """, (rs, row) -> new FinancialBoundary(
                instant(rs, "occurred_at"), rs.getInt("source_order"), rs.getLong("source_id")
            ), connectionId, connectionId, maximumEvents);
        if (boundary.isEmpty()) return;
        FinancialBoundary firstDropped = boundary.getFirst();
        jdbc.update("""
            delete from trading_ledger_event le where connection_id = ?
              and (occurred_at, 0, id) <= (?, ?, ?)
              and not exists (
                  select 1 from trading_retained_ledger_event_id retained where retained.id = le.id
              )
            """, connectionId, Timestamp.from(firstDropped.occurredAt()),
            firstDropped.sourceOrder(), firstDropped.sourceId());
        jdbc.update("""
            delete from trading_wallet_transaction where connection_id = ?
              and (occurred_at, 1, id) <= (?, ?, ?)
            """, connectionId, Timestamp.from(firstDropped.occurredAt()),
            firstDropped.sourceOrder(), firstDropped.sourceId());
    }

    @Transactional
    public void pruneFinancialEvents(long connectionId, Instant cutoff, int maximumEvents) {
        pruneFinancialEvents(connectionId, cutoff, maximumEvents, List.of());
    }

    @Transactional
    public void replaceEpisodes(long connectionId, List<EpisodeDraft> episodes, Map<Integer, BigDecimal> funding) {
        List<EpisodeSnapshot> existing = findEpisodeSnapshots(connectionId);
        List<List<EpisodeMatch>> assigned = EpisodeSnapshotMatcher.assign(episodes, existing).assignments();
        Set<Long> reusedEpisodeIds = new HashSet<>();
        Map<Integer, EpisodePreference> preferences = new HashMap<>();
        for (int index = 0; index < episodes.size(); index++) {
            EpisodeDraft episode = episodes.get(index);
            long openingFillId = episode.events().getFirst().fillId();
            List<EpisodeMatch> matches = assigned.get(index);
            EpisodeSnapshot exact = matches.stream().map(EpisodeMatch::snapshot)
                .filter(snapshot -> snapshot.openingFillId() == openingFillId)
                .findFirst()
                .orElse(null);
            if (exact != null) reusedEpisodeIds.add(exact.id());
            EpisodeSnapshot primary = exact == null ? matches.stream()
                .max(Comparator
                    .comparingInt(EpisodeMatch::overlap)
                    .thenComparing(match -> match.snapshot().id(), Comparator.reverseOrder()))
                .map(EpisodeMatch::snapshot)
                .orElse(null) : exact;
            String memo = primary == null ? null : primary.memo();
            if ((memo == null || memo.isBlank()) && !matches.isEmpty()) {
                memo = matches.stream().map(EpisodeMatch::snapshot).map(EpisodeSnapshot::memo)
                    .filter(value -> value != null && !value.isBlank()).findFirst().orElse(null);
            }
            preferences.put(index, new EpisodePreference(
                memo,
                matches.stream().map(EpisodeMatch::snapshot).anyMatch(EpisodeSnapshot::important),
                matches.stream().map(EpisodeMatch::snapshot).anyMatch(EpisodeSnapshot::hidden)
            ));
        }
        existing.stream().filter(snapshot -> !reusedEpisodeIds.contains(snapshot.id())).forEach(snapshot ->
            jdbc.update(
                "delete from trading_position_episode where id = ? and connection_id = ?",
                snapshot.id(), connectionId
            )
        );
        for (int index = 0; index < episodes.size(); index++) {
            EpisodeDraft episode = episodes.get(index);
            EpisodePreference preference = preferences.get(index);
            BigDecimal fundingFee = funding.getOrDefault(index, BigDecimal.ZERO);
            Map<String, BigDecimal> commissions = commissionBreakdown(episode);
            String pnlAsset = settlementAsset(episode.symbol());
            BigDecimal settlementCommission = commissions.getOrDefault(pnlAsset, BigDecimal.ZERO);
            boolean complete = commissions.keySet().stream().allMatch(pnlAsset::equals);
            BigDecimal net = episode.realizedPnl().subtract(settlementCommission).add(fundingFee);
            String outcome = episode.closedAt() == null ? null
                : net.signum() > 0 ? "PROFIT" : net.signum() < 0 ? "LOSS" : "BREAKEVEN";
            long openingFillId = episode.events().getFirst().fillId();
            Long episodeId = jdbc.queryForObject("""
                insert into trading_position_episode (
                    connection_id, market_symbol_id, opening_fill_id, position_key, direction, status,
                    opened_at, closed_at,
                    entry_quantity, exit_quantity, realized_pnl, commission, funding_fee, net_pnl,
                    funding_allocation_status, pnl_asset, commission_by_asset, financials_complete,
                    outcome, memo, important, hidden, reconstruction_version, created_at, updated_at
                ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, 1,
                    current_timestamp, current_timestamp)
                on conflict (connection_id, opening_fill_id, position_key, direction) do update set
                    market_symbol_id = excluded.market_symbol_id, status = excluded.status,
                    opened_at = excluded.opened_at, closed_at = excluded.closed_at,
                    entry_quantity = excluded.entry_quantity, exit_quantity = excluded.exit_quantity,
                    realized_pnl = excluded.realized_pnl, commission = excluded.commission,
                    funding_fee = excluded.funding_fee, net_pnl = excluded.net_pnl,
                    funding_allocation_status = excluded.funding_allocation_status,
                    pnl_asset = excluded.pnl_asset, commission_by_asset = excluded.commission_by_asset,
                    financials_complete = excluded.financials_complete, outcome = excluded.outcome,
                    memo = excluded.memo, important = excluded.important, hidden = excluded.hidden,
                    reconstruction_version = excluded.reconstruction_version, updated_at = current_timestamp
                returning id
                """, Long.class, connectionId, episode.marketSymbolId(), openingFillId,
                episode.positionKey(), episode.direction(), episode.closedAt() == null ? "OPEN" : "CLOSED",
                Timestamp.from(episode.openedAt()), episode.closedAt() == null ? null : Timestamp.from(episode.closedAt()),
                episode.entryQuantity(), episode.exitQuantity(), episode.realizedPnl(), settlementCommission,
                fundingFee, net, fundingFee.signum() == 0 ? "NONE" : "ALLOCATED", pnlAsset,
                commissionJson(commissions), complete, outcome,
                preference.memo(), preference.important(), preference.hidden());
            jdbc.update("delete from trading_position_event where episode_id = ?", episodeId);
            int sequence = 1;
            for (EventDraft event : episode.events()) {
                jdbc.update("""
                    insert into trading_position_event (
                        episode_id, fill_id, event_sequence, event_type, allocated_quantity,
                        allocated_realized_pnl, allocated_commission, position_quantity_after
                    ) values (?, ?, ?, ?, ?, ?, ?, ?)
                    """, episodeId, event.fillId(), sequence++, event.type(), event.allocatedQuantity(),
                    event.allocatedRealizedPnl(), event.allocatedCommission(), event.positionQuantityAfter());
            }
        }
    }

    @Transactional
    public void rebuildSymbolSummary(long connectionId) {
        jdbc.update("delete from trading_symbol_summary where connection_id = ?", connectionId);
        jdbc.update("""
            insert into trading_symbol_summary (
                connection_id, market_symbol_id, pnl_asset, closed_episode_count,
                gross_profit, gross_loss, net_pnl, incomplete_financial_episode_count, updated_at
            )
            select e.connection_id, e.market_symbol_id, e.pnl_asset, count(*),
                   sum(case when e.net_pnl > 0 then e.net_pnl else 0 end),
                   sum(case when e.net_pnl < 0 then -e.net_pnl else 0 end),
                   sum(e.net_pnl),
                   count(*) filter (where not e.financials_complete), current_timestamp
            from trading_position_episode e
            where e.connection_id = ? and e.status = 'CLOSED'
              and e.closed_at is not null and e.pnl_asset is not null
            group by e.connection_id, e.market_symbol_id, e.pnl_asset
            """, connectionId);
    }

    public List<SymbolSummaryRecord> findSymbolSummaries(long connectionId) {
        return jdbc.query("""
            select s.symbol, ss.pnl_asset, ss.closed_episode_count, ss.gross_profit,
                   ss.gross_loss, ss.net_pnl, ss.incomplete_financial_episode_count
            from trading_symbol_summary ss
            join market_symbol s on s.id = ss.market_symbol_id
            where ss.connection_id = ?
            order by s.symbol, ss.pnl_asset
            """, (rs, row) -> new SymbolSummaryRecord(
                rs.getString("symbol"), rs.getString("pnl_asset"),
                rs.getLong("closed_episode_count"), rs.getBigDecimal("gross_profit"),
                rs.getBigDecimal("gross_loss"), rs.getBigDecimal("net_pnl"),
                rs.getLong("incomplete_financial_episode_count")
            ), connectionId);
    }

    public List<LedgerRecord> findFundingEvents(long connectionId) {
        return jdbc.query("""
            select id, symbol, amount, occurred_at from trading_ledger_event
            where connection_id = ? and event_type = 'FUNDING_FEE' order by occurred_at, id
            """, (rs, row) -> new LedgerRecord(
                rs.getLong("id"), rs.getString("symbol"), rs.getBigDecimal("amount"),
                instant(rs, "occurred_at")
            ), connectionId);
    }

    public void updateMemo(long connectionId, long episodeId, String memo) {
        int changed = jdbc.update("""
            update trading_position_episode set memo = ?, updated_at = current_timestamp
            where id = ? and connection_id = ?
            """, memo, episodeId, connectionId);
        if (changed == 0) throw new org.springframework.dao.EmptyResultDataAccessException(1);
    }

    public String lockConnection(long connectionId) {
        return jdbc.queryForObject("select status from trading_exchange_connection where id = ? for update",
            String.class, connectionId);
    }

    public long findConnectionOwnerId(long connectionId) {
        Long userAccountId = jdbc.queryForObject(
            "select user_account_id from trading_exchange_connection where id = ?",
            Long.class,
            connectionId
        );
        if (userAccountId == null) throw new org.springframework.dao.EmptyResultDataAccessException(1);
        return userAccountId;
    }

    public void lockUserAccount(long userAccountId) {
        jdbc.queryForObject(
            "select id from user_account where id = ? for update",
            Long.class,
            userAccountId
        );
    }

    public List<DownloadWindowRecord> findCoverageDownloadWindows(UUID jobId) {
        return jdbc.query("""
            with recursive lineage as (
                select id, history_parent_job_id, 0 depth from trading_sync_job where id = ?
                union all
                select parent.id, parent.history_parent_job_id, child.depth + 1
                from trading_sync_job parent join lineage child on parent.id = child.history_parent_job_id
            ), latest as (
                select distinct on (w.download_kind, w.range_start, w.range_end) w.*, l.depth
                from trading_async_download_window w join lineage l on l.id = w.sync_job_id
                order by w.download_kind, w.range_start, w.range_end, l.depth
            )
            select * from latest order by range_end desc, download_kind
            """, (rs, row) -> new DownloadWindowRecord(
                rs.getString("download_kind"), instant(rs, "range_start"), instant(rs, "range_end"),
                rs.getString("download_id"), rs.getString("status"), rs.getInt("attempt_count"),
                rs.getString("last_error_code")
            ), jobId);
    }

    public long countImportantEpisodes(long connectionId) {
        Long count = jdbc.queryForObject(
            "select count(*) from trading_position_episode where connection_id = ? and important",
            Long.class,
            connectionId
        );
        return count == null ? 0L : count;
    }

    public long countImportantEpisodesForUser(long userAccountId) {
        Long count = jdbc.queryForObject("""
            select count(*)
            from trading_position_episode e
            join trading_exchange_connection c on c.id = e.connection_id
            where c.user_account_id = ? and e.important
            """, Long.class, userAccountId);
        return count == null ? 0L : count;
    }

    public void updateEpisodeState(
        long connectionId,
        long episodeId,
        Boolean important,
        Boolean hidden
    ) {
        int changed = jdbc.update("""
            update trading_position_episode
            set important = coalesce(?, important), hidden = coalesce(?, hidden),
                updated_at = current_timestamp
            where id = ? and connection_id = ?
            """, important, hidden, episodeId, connectionId);
        if (changed == 0) throw new org.springframework.dao.EmptyResultDataAccessException(1);
    }

    public long maxEpisodeId(long connectionId) {
        Long value = jdbc.queryForObject(
            "select coalesce(max(id), 0) from trading_position_episode where connection_id = ?",
            Long.class,
            connectionId
        );
        return value == null ? 0L : value;
    }

    public List<EpisodeRecord> findEpisodes(
        long connectionId,
        long snapshotMaxId,
        Instant from,
        Instant to,
        Instant cursorOpenedAt,
        Long cursorId,
        String symbol,
        String positionSide,
        String outcome,
        Boolean important,
        String visibility,
        int limit
    ) {
        StringBuilder sql = new StringBuilder(EPISODE_SELECT);
        sql.append(" where e.connection_id = ? and e.id <= ?");
        List<Object> args = new ArrayList<>(List.of(connectionId, snapshotMaxId));
        if (from != null) {
            sql.append(" and e.opened_at >= ?");
            args.add(Timestamp.from(from));
        }
        if (to != null) {
            sql.append(" and e.opened_at < ?");
            args.add(Timestamp.from(to));
        }
        if (cursorOpenedAt != null) {
            sql.append(" and (e.opened_at < ? or (e.opened_at = ? and e.id < ?))");
            args.add(Timestamp.from(cursorOpenedAt));
            args.add(Timestamp.from(cursorOpenedAt));
            args.add(cursorId);
        }
        if (symbol != null) {
            sql.append(" and s.symbol = ?");
            args.add(symbol);
        }
        if (positionSide != null) {
            sql.append(" and e.position_key = ?");
            args.add(positionSide);
        }
        if (outcome != null) {
            sql.append(" and e.outcome = ?");
            args.add(outcome);
        }
        appendEpisodeStateFilters(sql, args, important, visibility);
        sql.append(" order by e.opened_at desc, e.id desc limit ?");
        args.add(limit);
        return jdbc.query(sql.toString(), (rs, row) -> episode(rs), args.toArray());
    }

    public List<EpisodeRecord> findEpisodes(
        long connectionId,
        long snapshotMaxId,
        Instant from,
        Instant to,
        Instant cursorOpenedAt,
        Long cursorId,
        String symbol,
        String positionSide,
        String outcome,
        int limit
    ) {
        return findEpisodes(
            connectionId, snapshotMaxId, from, to, cursorOpenedAt, cursorId,
            symbol, positionSide, outcome, null, "VISIBLE", limit
        );
    }

    public long countEpisodes(
        long connectionId,
        Instant from,
        Instant to,
        String symbol,
        String positionSide,
        String outcome,
        Boolean important,
        String visibility
    ) {
        StringBuilder sql = new StringBuilder("""
            select count(*) from trading_position_episode e
            join market_symbol s on s.id = e.market_symbol_id
            where e.connection_id = ?
            """);
        List<Object> args = new ArrayList<>(List.of(connectionId));
        appendEpisodeRange(sql, args, from, to);
        appendEpisodeFilters(sql, args, symbol, positionSide, outcome, important, visibility);
        Long value = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return value == null ? 0L : value;
    }

    public long countEpisodes(
        long connectionId,
        Instant from,
        Instant to,
        String symbol,
        String positionSide,
        String outcome
    ) {
        return countEpisodes(connectionId, from, to, symbol, positionSide, outcome, null, "VISIBLE");
    }

    public List<EpisodeRecord> findEpisodePage(
        long connectionId,
        Instant from,
        Instant to,
        String symbol,
        String positionSide,
        String outcome,
        Boolean important,
        String visibility,
        int limit,
        long offset
    ) {
        StringBuilder sql = new StringBuilder(EPISODE_SELECT);
        sql.append(" where e.connection_id = ?");
        List<Object> args = new ArrayList<>(List.of(connectionId));
        appendEpisodeRange(sql, args, from, to);
        appendEpisodeFilters(sql, args, symbol, positionSide, outcome, important, visibility);
        sql.append(" order by e.opened_at desc, e.id desc limit ? offset ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), (rs, row) -> episode(rs), args.toArray());
    }

    public List<EpisodeRecord> findEpisodePage(
        long connectionId,
        Instant from,
        Instant to,
        String symbol,
        String positionSide,
        String outcome,
        int limit,
        long offset
    ) {
        return findEpisodePage(
            connectionId, from, to, symbol, positionSide, outcome, null, "VISIBLE", limit, offset
        );
    }

    public long maxLedgerEventId(long connectionId) {
        Long value = jdbc.queryForObject(
            "select coalesce(max(id), 0) from trading_ledger_event where connection_id = ?",
            Long.class,
            connectionId
        );
        return value == null ? 0L : value;
    }

    public List<LedgerEventRecord> findLedgerEvents(
        long connectionId,
        long snapshotMaxId,
        Instant from,
        Instant to,
        Instant cursorOccurredAt,
        Long cursorId,
        String eventType,
        int limit
    ) {
        StringBuilder sql = new StringBuilder("""
            select * from trading_ledger_event where connection_id = ? and id <= ?
            """);
        List<Object> args = new ArrayList<>(List.of(connectionId, snapshotMaxId));
        if (from != null) {
            sql.append(" and occurred_at >= ?");
            args.add(Timestamp.from(from));
        }
        if (to != null) {
            sql.append(" and occurred_at < ?");
            args.add(Timestamp.from(to));
        }
        if (cursorOccurredAt != null) {
            sql.append(" and (occurred_at < ? or (occurred_at = ? and id < ?))");
            args.add(Timestamp.from(cursorOccurredAt));
            args.add(Timestamp.from(cursorOccurredAt));
            args.add(cursorId);
        }
        if (eventType != null) {
            sql.append(" and event_type = ?");
            args.add(eventType);
        }
        sql.append(" order by occurred_at desc, id desc limit ?");
        args.add(limit);
        return jdbc.query(sql.toString(), (rs, row) -> ledgerEvent(rs), args.toArray());
    }

    public long countLedgerEvents(long connectionId, Instant from, Instant to, String eventType) {
        StringBuilder sql = new StringBuilder(
            "select count(*) from trading_ledger_event where connection_id = ?"
        );
        List<Object> args = new ArrayList<>(List.of(connectionId));
        appendLedgerRange(sql, args, from, to);
        appendLedgerFilter(sql, args, eventType);
        Long value = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return value == null ? 0L : value;
    }

    public List<LedgerEventRecord> findLedgerEventPage(
        long connectionId,
        Instant from,
        Instant to,
        String eventType,
        int limit,
        long offset
    ) {
        StringBuilder sql = new StringBuilder(
            "select * from trading_ledger_event where connection_id = ?"
        );
        List<Object> args = new ArrayList<>(List.of(connectionId));
        appendLedgerRange(sql, args, from, to);
        appendLedgerFilter(sql, args, eventType);
        sql.append(" order by occurred_at desc, id desc limit ? offset ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), (rs, row) -> ledgerEvent(rs), args.toArray());
    }

    public Optional<EpisodeRecord> findEpisode(long connectionId, long episodeId) {
        List<EpisodeRecord> results = jdbc.query(
            EPISODE_SELECT + " where e.connection_id = ? and e.id = ?",
            (rs, row) -> episode(rs), connectionId, episodeId
        );
        return results.stream().findFirst();
    }

    public List<HiddenEpisodeCountRecord> countHiddenEpisodesByDate(
        long connectionId,
        Instant from,
        Instant to,
        String symbol,
        String positionSide,
        String outcome,
        Boolean important,
        String groupTimeZone
    ) {
        StringBuilder sql = new StringBuilder("""
            select date(e.opened_at at time zone ?) trading_date, count(*) hidden_count
            from trading_position_episode e
            join market_symbol s on s.id = e.market_symbol_id
            where e.connection_id = ? and e.hidden
            """);
        List<Object> args = new ArrayList<>(List.of(groupTimeZone, connectionId));
        appendEpisodeRange(sql, args, from, to);
        appendEpisodeFilters(sql, args, symbol, positionSide, outcome, important, "ALL");
        sql.append(" group by trading_date order by trading_date desc");
        return jdbc.query(sql.toString(), (rs, row) -> new HiddenEpisodeCountRecord(
            rs.getObject("trading_date", LocalDate.class), rs.getLong("hidden_count")
        ), args.toArray());
    }

    public List<EpisodeCalendarRecord> episodeCalendar(
        long connectionId,
        Instant from,
        Instant to,
        String symbol,
        String positionSide,
        String outcome,
        Boolean important,
        String visibility,
        String groupTimeZone
    ) {
        StringBuilder sql = new StringBuilder("""
            select date(e.opened_at at time zone ?) trading_date, e.pnl_asset,
                   count(*) episode_count, coalesce(sum(e.net_pnl), 0) net_pnl
            from trading_position_episode e
            join market_symbol s on s.id = e.market_symbol_id
            where e.connection_id = ?
            """);
        List<Object> args = new ArrayList<>(List.of(groupTimeZone, connectionId));
        appendEpisodeRange(sql, args, from, to);
        appendEpisodeFilters(sql, args, symbol, positionSide, outcome, important, visibility);
        sql.append(" group by trading_date, e.pnl_asset order by trading_date, e.pnl_asset");
        return jdbc.query(sql.toString(), (rs, row) -> new EpisodeCalendarRecord(
            rs.getObject("trading_date", LocalDate.class), rs.getString("pnl_asset"),
            rs.getLong("episode_count"), rs.getBigDecimal("net_pnl")
        ), args.toArray());
    }

    public List<EventRecord> findEpisodeEvents(long connectionId, long episodeId) {
        return jdbc.query("""
            select pe.event_sequence, pe.event_type, pe.allocated_quantity, pe.position_quantity_after,
                   pe.allocated_realized_pnl, pe.allocated_commission,
                   f.id fill_id, f.exchange_trade_id, f.exchange_order_id, f.executed_at_epoch_ms,
                   f.executed_at, f.side, f.position_side, f.price, f.quantity, f.quote_quantity,
                   f.commission, f.commission_asset, f.realized_pnl, f.maker
            from trading_position_event pe
            join trading_position_episode e on e.id = pe.episode_id
            join trading_fill f on f.id = pe.fill_id
            where e.connection_id = ? and pe.episode_id = ? order by pe.event_sequence
            """, (rs, row) -> new EventRecord(
                rs.getInt("event_sequence"), rs.getString("event_type"), rs.getBigDecimal("allocated_quantity"),
                rs.getBigDecimal("position_quantity_after"), rs.getBigDecimal("allocated_realized_pnl"),
                rs.getBigDecimal("allocated_commission"), rs.getLong("fill_id"),
                rs.getLong("exchange_trade_id"), rs.getLong("exchange_order_id"),
                rs.getLong("executed_at_epoch_ms"), instant(rs, "executed_at"), rs.getString("side"),
                rs.getString("position_side"), rs.getBigDecimal("price"), rs.getBigDecimal("quantity"),
                rs.getBigDecimal("quote_quantity"), rs.getBigDecimal("commission"),
                rs.getString("commission_asset"), rs.getBigDecimal("realized_pnl"), rs.getBoolean("maker")
            ), connectionId, episodeId);
    }

    public List<CandleRecord> findCandles(long marketSymbolId, String timeframe, Instant executedAt, int limit) {
        List<CandleRecord> candles = new ArrayList<>(jdbc.query("""
            select open_time, close_time, open_price, high_price, low_price, close_price, volume
            from kline_candle
            where market_symbol_id = ? and interval_code = ? and open_time <= ?
            order by open_time desc limit ?
            """, (rs, row) -> candle(rs), marketSymbolId, timeframe, Timestamp.from(executedAt), limit));
        java.util.Collections.reverse(candles);
        return candles;
    }

    public List<CandleRecord> findCandlesAfter(
        long marketSymbolId,
        String timeframe,
        Instant executedAt,
        Instant finalExitAt,
        int limit
    ) {
        if (finalExitAt == null) {
            return jdbc.query("""
                select open_time, close_time, open_price, high_price, low_price, close_price, volume
                from kline_candle
                where market_symbol_id = ? and interval_code = ? and open_time > ?
                order by open_time asc limit ?
                """, (rs, row) -> candle(rs),
                marketSymbolId, timeframe, Timestamp.from(executedAt), limit);
        }
        return jdbc.query("""
            select open_time, close_time, open_price, high_price, low_price, close_price, volume
            from kline_candle
            where market_symbol_id = ? and interval_code = ? and open_time > ? and open_time <= ?
            order by open_time asc limit ?
            """, (rs, row) -> candle(rs),
            marketSymbolId, timeframe, Timestamp.from(executedAt), Timestamp.from(finalExitAt), limit);
    }

    private CandleRecord candle(ResultSet rs) throws SQLException {
        return new CandleRecord(
            instant(rs, "open_time"), instant(rs, "close_time"), rs.getBigDecimal("open_price"),
            rs.getBigDecimal("high_price"), rs.getBigDecimal("low_price"),
            rs.getBigDecimal("close_price"), rs.getBigDecimal("volume")
        );
    }

    public List<DailyFinancialRecord> dailyTradeFinancials(long connectionId, Instant from, Instant to) {
        return jdbc.query("""
            select date_trunc('day', f.executed_at) trading_day,
                   sum(f.realized_pnl) realized_pnl,
                   sum(case when f.commission_asset = s.quote_asset then f.commission else 0 end) commission
            from trading_fill f join market_symbol s on s.id = f.market_symbol_id
            where f.connection_id = ? and f.executed_at >= ? and f.executed_at < ?
            group by date_trunc('day', f.executed_at) order by trading_day
            """, (rs, row) -> new DailyFinancialRecord(
                instant(rs, "trading_day"), rs.getBigDecimal("realized_pnl"), rs.getBigDecimal("commission"),
                BigDecimal.ZERO
            ), connectionId, Timestamp.from(from), Timestamp.from(to));
    }

    public List<DailyFinancialRecord> dailyFunding(long connectionId, Instant from, Instant to) {
        return jdbc.query("""
            select date_trunc('day', occurred_at) trading_day, sum(amount) funding_fee
            from trading_ledger_event
            where connection_id = ? and event_type = 'FUNDING_FEE'
              and occurred_at >= ? and occurred_at < ?
            group by date_trunc('day', occurred_at) order by trading_day
            """, (rs, row) -> new DailyFinancialRecord(
                instant(rs, "trading_day"), BigDecimal.ZERO, BigDecimal.ZERO,
                rs.getBigDecimal("funding_fee")
            ), connectionId, Timestamp.from(from), Timestamp.from(to));
    }

    public List<DailyTransferRecord> dailyTransfers(long connectionId, Instant from, Instant to) {
        return jdbc.query("""
            select date_trunc('day', occurred_at) trading_day,
                   sum(case when amount > 0 then amount else 0 end) deposits,
                   sum(case when amount < 0 then -amount else 0 end) withdrawals
            from trading_ledger_event
            where connection_id = ? and event_type = 'FUTURES_WALLET_TRANSFER'
              and occurred_at >= ? and occurred_at < ?
            group by date_trunc('day', occurred_at) order by trading_day
            """, (rs, row) -> new DailyTransferRecord(
                instant(rs, "trading_day"), rs.getBigDecimal("deposits"),
                rs.getBigDecimal("withdrawals")
            ), connectionId, Timestamp.from(from), Timestamp.from(to));
    }

    private EpisodeRecord episode(ResultSet rs) throws SQLException {
        return new EpisodeRecord(
            rs.getLong("id"), rs.getLong("market_symbol_id"), rs.getString("symbol"),
            rs.getString("position_key"), rs.getString("direction"), rs.getString("status"),
            instant(rs, "opened_at"), nullableInstant(rs, "closed_at"), rs.getBigDecimal("entry_quantity"),
            rs.getBigDecimal("exit_quantity"), rs.getBigDecimal("average_entry_price"),
            rs.getBigDecimal("average_exit_price"), rs.getInt("fill_count"),
            rs.getBigDecimal("realized_pnl"), rs.getBigDecimal("commission"),
            rs.getBigDecimal("funding_fee"), rs.getBigDecimal("net_pnl"), rs.getString("pnl_asset"),
            rs.getString("commission_by_asset"), rs.getBoolean("financials_complete"),
            rs.getString("funding_allocation_status"), rs.getString("outcome"), rs.getString("memo"),
            rs.getBoolean("important"), rs.getBoolean("hidden"),
            rs.getBigDecimal("initial_entry_price"), rs.getBigDecimal("final_exit_price")
        );
    }

    private LedgerEventRecord ledgerEvent(ResultSet rs) throws SQLException {
        return new LedgerEventRecord(
            rs.getLong("id"), rs.getLong("exchange_transaction_id"), rs.getString("event_type"),
            rs.getString("income_type"), rs.getString("asset"), rs.getString("symbol"),
            rs.getBigDecimal("amount"), rs.getLong("occurred_at_epoch_ms"), instant(rs, "occurred_at")
        );
    }

    private void appendEpisodeFilters(
        StringBuilder sql,
        List<Object> args,
        String symbol,
        String positionSide,
        String outcome,
        Boolean important,
        String visibility
    ) {
        if (symbol != null) {
            sql.append(" and s.symbol = ?");
            args.add(symbol);
        }
        if (positionSide != null) {
            sql.append(" and e.position_key = ?");
            args.add(positionSide);
        }
        if (outcome != null) {
            sql.append(" and e.outcome = ?");
            args.add(outcome);
        }
        appendEpisodeStateFilters(sql, args, important, visibility);
    }

    private void appendEpisodeStateFilters(
        StringBuilder sql,
        List<Object> args,
        Boolean important,
        String visibility
    ) {
        if (important != null) {
            sql.append(" and e.important = ?");
            args.add(important);
        }
        if ("VISIBLE".equals(visibility)) sql.append(" and not e.hidden");
        if ("HIDDEN".equals(visibility)) sql.append(" and e.hidden");
    }

    private void appendEpisodeRange(StringBuilder sql, List<Object> args, Instant from, Instant to) {
        if (from == null) return;
        sql.append(" and e.opened_at >= ? and e.opened_at < ?");
        args.add(Timestamp.from(from));
        args.add(Timestamp.from(to));
    }

    private void appendLedgerRange(StringBuilder sql, List<Object> args, Instant from, Instant to) {
        if (from == null) return;
        sql.append(" and occurred_at >= ? and occurred_at < ?");
        args.add(Timestamp.from(from));
        args.add(Timestamp.from(to));
    }

    private void appendLedgerFilter(StringBuilder sql, List<Object> args, String eventType) {
        if (eventType == null) return;
        sql.append(" and event_type = ?");
        args.add(eventType);
    }

    private ConnectionRecord connection(ResultSet rs) throws SQLException {
        return new ConnectionRecord(
            rs.getLong("id"), rs.getBytes("encrypted_api_key"), rs.getBytes("api_key_iv"),
            rs.getBytes("encrypted_api_secret"), rs.getBytes("api_secret_iv"),
            rs.getString("api_key_fingerprint"), rs.getString("status"),
            nullableInstant(rs, "last_synced_at"), instant(rs, "created_at")
        );
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getTimestamp(column).toInstant();
    }

    private static Instant nullableInstant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private Map<String, BigDecimal> commissionBreakdown(EpisodeDraft episode) {
        Map<String, BigDecimal> result = new java.util.TreeMap<>();
        for (EventDraft event : episode.events()) {
            String asset = jdbc.queryForObject(
                "select commission_asset from trading_fill where id = ?", String.class, event.fillId()
            );
            result.merge(asset, event.allocatedCommission(), BigDecimal::add);
        }
        return result;
    }

    private String settlementAsset(String symbol) {
        if (symbol.endsWith("USDC")) return "USDC";
        if (symbol.endsWith("FDUSD")) return "FDUSD";
        return "USDT";
    }

    private String commissionJson(Map<String, BigDecimal> commissions) {
        return commissions.entrySet().stream()
            .map(entry -> "\"" + entry.getKey().replace("\"", "") + "\":\"" + entry.getValue().toPlainString() + "\"")
            .collect(java.util.stream.Collectors.joining(",", "{", "}"));
    }

    public record ConnectionRecord(
        long id, byte[] encryptedApiKey, byte[] apiKeyIv, byte[] encryptedSecret, byte[] secretIv,
        String fingerprint, String status, Instant lastSyncedAt, Instant createdAt
    ) {
    }

    public record UnidentifiedConnectionRecord(
        long id, String fingerprint, byte[] encryptedApiKey, byte[] apiKeyIv,
        byte[] encryptedSecret, byte[] secretIv
    ) {
    }

    public record JournalEntitlementRecord(
        long userAccountId,
        String tier,
        Instant validFrom,
        Instant validUntil,
        String source,
        long updatedByUserAccountId,
        Instant createdAt,
        Instant updatedAt
    ) {
    }

    public record SyncJobRecord(
        UUID id, String type, String status, Instant from, Instant to, int importedFills,
        int importedLedgerEvents, int importedDeposits, int importedWithdrawals,
        String errorCode, List<String> enabledPermissions,
        Instant createdAt, Instant startedAt, Instant completedAt
    ) {
    }

    public record ConnectionCoverageRecord(
        String lastSyncedJournalTier,
        Instant coverageFrom,
        Instant coverageTo,
        Integer historyYears
    ) {
        public ConnectionCoverageRecord(String lastSyncedJournalTier, Instant coverageFrom, Instant coverageTo) {
            this(lastSyncedJournalTier, coverageFrom, coverageTo, null);
        }
    }

    @Transactional
    public UUID completePartiallyAndDeferHistory(UUID jobId, long connectionId, Instant coverageFrom,
                                                Instant coverageTo, Instant retryAt) {
        lockConnection(connectionId);
        var existing = jdbc.query("select id from trading_sync_job where history_parent_job_id = ?",
            (rs, row) -> rs.getObject(1, UUID.class), jobId);
        if (!existing.isEmpty()) return existing.getFirst();
        jdbc.update("""
            update trading_sync_job set status = 'PARTIALLY_COMPLETED', error_code = null,
                error_permission_types = null, archive_retry_at = ?,
                completed_at = current_timestamp where id = ? and connection_id = ?
            """, Timestamp.from(retryAt), jobId, connectionId);
        UUID historyId = UUID.randomUUID();
        int inserted = jdbc.update("""
            insert into trading_sync_job (id, connection_id, sync_type, status, requested_from, requested_to,
                                         history_parent_job_id, archive_retry_at, created_at)
            select ?, ?, 'BACKFILL', 'WAITING_QUOTA', min(range_start), max(range_end), ?, ?, current_timestamp
            from trading_async_download_window where sync_job_id = ? and status <> 'IMPORTED'
            having count(*) > 0
            """, historyId, connectionId, jobId, Timestamp.from(retryAt), jobId);
        if (inserted != 1) throw new IllegalStateException("Partial sync has no pending history windows.");
        jdbc.update("""
            insert into trading_async_download_window (sync_job_id, download_kind, range_start, range_end,
                download_id, status, attempt_count, next_poll_at, expires_at, last_error_code, created_at, updated_at)
            select ?, download_kind, range_start, range_end, download_id, status, attempt_count,
                next_poll_at, expires_at, last_error_code, current_timestamp, current_timestamp
            from trading_async_download_window where sync_job_id = ? and status <> 'IMPORTED'
            """, historyId, jobId);
        if (coverageFrom != null) {
            jdbc.update("""
                update trading_exchange_connection set last_synced_at = case
                        when last_synced_at is null or ? > last_synced_at then ?
                        else last_synced_at end,
                    journal_coverage_from = case
                        when journal_coverage_from is null or ? < journal_coverage_from then ?
                        else journal_coverage_from end,
                    journal_coverage_to = case
                        when journal_coverage_to is null or ? > journal_coverage_to then ?
                        else journal_coverage_to end,
                    updated_at = current_timestamp where id = ?
                """, Timestamp.from(coverageTo), Timestamp.from(coverageTo),
                Timestamp.from(coverageFrom), Timestamp.from(coverageFrom),
                Timestamp.from(coverageTo), Timestamp.from(coverageTo), connectionId);
        }
        return historyId;
    }

    public record DownloadWindow(String kind, Instant from, Instant to) {
    }

    public record DownloadWindowRecord(
        String kind, Instant from, Instant to, String downloadId, String status,
        int attemptCount, String errorCode
    ) {
    }

    public record ImportedFill(
        long tradeId, long orderId, String symbol, String side, String positionSide,
        BigDecimal price, BigDecimal quantity, BigDecimal quoteQuantity, BigDecimal commission,
        String commissionAsset, BigDecimal realizedPnl, long executedAtEpochMs, boolean maker
    ) {
    }

    public record ImportedLedgerEvent(
        long transactionId, String incomeType, String asset, String symbol, BigDecimal amount,
        long occurredAtEpochMs
    ) {
    }

    public record ImportedWalletTransaction(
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

    public record WalletTransactionRecord(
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

    private record FinancialBoundary(Instant occurredAt, int sourceOrder, long sourceId) {
    }

    private record EpisodeSnapshotBase(
        long id,
        long marketSymbolId,
        long openingFillId,
        String positionKey,
        String direction,
        String memo,
        boolean important,
        boolean hidden
    ) {
    }

    private record EpisodePreference(String memo, boolean important, boolean hidden) {
    }

    public record EpisodeSnapshot(
        long id,
        long marketSymbolId,
        long openingFillId,
        String positionKey,
        String direction,
        String memo,
        boolean important,
        boolean hidden,
        Set<Long> fillIds
    ) {
    }

    public record LedgerRecord(long id, String symbol, BigDecimal amount, Instant occurredAt) {
        public LedgerRecord(String symbol, BigDecimal amount, Instant occurredAt) {
            this(0L, symbol, amount, occurredAt);
        }
    }

    public record LedgerEventRecord(
        long id, long transactionId, String eventType, String incomeType, String asset, String symbol,
        BigDecimal amount, long occurredAtEpochMs, Instant occurredAt
    ) {
    }

    public record EpisodeRecord(
        long id, long marketSymbolId, String symbol, String positionKey, String direction, String status,
        Instant openedAt, Instant closedAt, BigDecimal entryQuantity, BigDecimal exitQuantity,
        BigDecimal averageEntryPrice, BigDecimal averageExitPrice, int fillCount,
        BigDecimal realizedPnl, BigDecimal commission, BigDecimal fundingFee, BigDecimal netPnl,
        String pnlAsset, String commissionByAsset, boolean financialsComplete,
        String fundingAllocationStatus, String outcome, String memo, boolean important, boolean hidden,
        BigDecimal initialEntryPrice, BigDecimal finalExitPrice
    ) {
        public EpisodeRecord(
            long id, long marketSymbolId, String symbol, String positionKey, String direction, String status,
            Instant openedAt, Instant closedAt, BigDecimal entryQuantity, BigDecimal exitQuantity,
            BigDecimal averageEntryPrice, BigDecimal averageExitPrice, int fillCount,
            BigDecimal realizedPnl, BigDecimal commission, BigDecimal fundingFee, BigDecimal netPnl,
            String pnlAsset, String commissionByAsset, boolean financialsComplete,
            String fundingAllocationStatus, String outcome, String memo, boolean important, boolean hidden
        ) {
            this(
                id, marketSymbolId, symbol, positionKey, direction, status, openedAt, closedAt,
                entryQuantity, exitQuantity, averageEntryPrice, averageExitPrice, fillCount,
                realizedPnl, commission, fundingFee, netPnl, pnlAsset, commissionByAsset,
                financialsComplete, fundingAllocationStatus, outcome, memo, important, hidden, null, null
            );
        }

        public EpisodeRecord(
            long id, long marketSymbolId, String symbol, String positionKey, String direction, String status,
            Instant openedAt, Instant closedAt, BigDecimal entryQuantity, BigDecimal exitQuantity,
            BigDecimal averageEntryPrice, BigDecimal averageExitPrice, int fillCount,
            BigDecimal realizedPnl, BigDecimal commission, BigDecimal fundingFee, BigDecimal netPnl,
            String pnlAsset, String commissionByAsset, boolean financialsComplete,
            String fundingAllocationStatus, String outcome, String memo
        ) {
            this(
                id, marketSymbolId, symbol, positionKey, direction, status, openedAt, closedAt,
                entryQuantity, exitQuantity, averageEntryPrice, averageExitPrice, fillCount,
                realizedPnl, commission, fundingFee, netPnl, pnlAsset, commissionByAsset,
                financialsComplete, fundingAllocationStatus, outcome, memo, false, false
            );
        }
    }

    public record HiddenEpisodeCountRecord(LocalDate date, long count) {
    }

    public record EpisodeCalendarRecord(LocalDate date, String pnlAsset, long count, BigDecimal netPnl) {
    }

    public record EventRecord(
        int sequence, String type, BigDecimal allocatedQuantity, BigDecimal positionQuantityAfter,
        BigDecimal allocatedRealizedPnl, BigDecimal allocatedCommission, long fillId, long tradeId,
        long orderId, long executedAtEpochMs, Instant executedAt, String side, String positionSide,
        BigDecimal price, BigDecimal quantity, BigDecimal quoteQuantity, BigDecimal commission,
        String commissionAsset, BigDecimal realizedPnl, boolean maker
    ) {
    }

    public record CandleRecord(
        Instant openTime, Instant closeTime, BigDecimal open, BigDecimal high, BigDecimal low,
        BigDecimal close, BigDecimal volume
    ) {
    }

    public record DailyFinancialRecord(
        Instant day, BigDecimal realizedPnl, BigDecimal commission, BigDecimal fundingFee
    ) {
    }

    public record DailyTransferRecord(Instant day, BigDecimal deposits, BigDecimal withdrawals) {
    }

    public record SymbolSummaryRecord(
        String symbol, String pnlAsset, long closedEpisodeCount, BigDecimal grossProfit,
        BigDecimal grossLoss, BigDecimal netPnl, long incompleteFinancialEpisodeCount
    ) {
    }
}
