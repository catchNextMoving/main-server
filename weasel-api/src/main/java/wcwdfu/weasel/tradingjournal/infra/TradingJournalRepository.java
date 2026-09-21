package wcwdfu.weasel.tradingjournal.infra;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EventDraft;
import wcwdfu.weasel.tradingjournal.domain.TradingFill;

@Repository
public class TradingJournalRepository {

    private static final String EPISODE_SELECT = """
        select e.*, s.symbol,
               episode_stats.average_entry_price,
               episode_stats.average_exit_price,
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
        String fingerprint
    ) {
        return jdbc.queryForObject("""
            insert into trading_exchange_connection (
                user_account_id, exchange, market_type, encrypted_api_key, api_key_iv,
                encrypted_api_secret, api_secret_iv, encryption_key_version, api_key_fingerprint, status,
                credentials_destroyed_at, created_at, updated_at
            ) values (?, 'BINANCE', 'USD_M_FUTURES', ?, ?, ?, ?, 'v1', ?, 'ACTIVE', null, current_timestamp, current_timestamp)
            on conflict (user_account_id, exchange, market_type) do update set
                encrypted_api_key = excluded.encrypted_api_key,
                api_key_iv = excluded.api_key_iv,
                encrypted_api_secret = excluded.encrypted_api_secret,
                api_secret_iv = excluded.api_secret_iv,
                encryption_key_version = excluded.encryption_key_version,
                api_key_fingerprint = excluded.api_key_fingerprint,
                status = 'ACTIVE',
                credentials_destroyed_at = null,
                updated_at = current_timestamp
            returning id
            """, Long.class, userAccountId, apiKey, apiKeyIv, secret, secretIv, fingerprint);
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

    public void disableConnection(long userAccountId) {
        jdbc.update("""
            update trading_exchange_connection set encrypted_api_key = null, api_key_iv = null,
                encrypted_api_secret = null, api_secret_iv = null, encryption_key_version = null,
                status = 'DISABLED', credentials_destroyed_at = current_timestamp, updated_at = current_timestamp
            where user_account_id = ? and exchange = 'BINANCE' and market_type = 'USD_M_FUTURES'
            """, userAccountId);
    }

    public void createJob(UUID id, long connectionId, String type, Instant from, Instant to) {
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
                   imported_ledger_count, error_code, created_at, started_at, completed_at
            from trading_sync_job where connection_id = ? and id = ?
            """, (rs, row) -> new SyncJobRecord(
                rs.getObject("id", UUID.class), rs.getString("sync_type"), rs.getString("status"),
                instant(rs, "requested_from"), instant(rs, "requested_to"),
                rs.getInt("imported_fill_count"), rs.getInt("imported_ledger_count"),
                rs.getString("error_code"), instant(rs, "created_at"), nullableInstant(rs, "started_at"),
                nullableInstant(rs, "completed_at")
            ), connectionId, jobId);
        return results.stream().findFirst();
    }

    public Optional<UUID> findActiveJobId(long connectionId) {
        List<UUID> ids = jdbc.query("""
            select id from trading_sync_job
            where connection_id = ? and status in ('QUEUED', 'RUNNING')
            order by created_at desc limit 1
            """, (rs, row) -> rs.getObject(1, UUID.class), connectionId);
        return ids.stream().findFirst();
    }

    public Optional<UUID> findLatestFailedInitialJobId(long connectionId) {
        List<UUID> ids = jdbc.query("""
            select id from trading_sync_job
            where connection_id = ? and sync_type = 'INITIAL' and status = 'FAILED'
            order by created_at desc limit 1
            """, (rs, row) -> rs.getObject(1, UUID.class), connectionId);
        return ids.stream().findFirst();
    }

    public List<DownloadWindowRecord> findDownloadWindows(UUID jobId) {
        return jdbc.query("""
            select download_kind, range_start, range_end, download_id, status, attempt_count, last_error_code
            from trading_async_download_window
            where sync_job_id = ? order by range_start, download_kind desc
            """, (rs, row) -> new DownloadWindowRecord(
                rs.getString("download_kind"), instant(rs, "range_start"), instant(rs, "range_end"),
                rs.getString("download_id"), rs.getString("status"), rs.getInt("attempt_count"),
                rs.getString("last_error_code")
            ), jobId);
    }

    public boolean resumeJob(UUID jobId) {
        return jdbc.update("""
            update trading_sync_job set status = 'QUEUED', error_code = null, completed_at = null
            where id = ? and status = 'FAILED'
            """, jobId) == 1;
    }

    public void markJobRunning(UUID jobId) {
        jdbc.update("""
            update trading_sync_job set status = 'RUNNING', error_code = null,
                started_at = current_timestamp, completed_at = null where id = ?
            """, jobId);
    }

    public void updateDownload(UUID jobId, String kind, Instant from, String downloadId, String status) {
        jdbc.update("""
            update trading_async_download_window set download_id = coalesce(?, download_id), status = ?,
                attempt_count = attempt_count + 1, updated_at = current_timestamp
            where sync_job_id = ? and download_kind = ? and range_start = ?
            """, downloadId, status, jobId, kind, Timestamp.from(from));
    }

    public void addImportedCounts(UUID jobId, int fills, int ledger) {
        jdbc.update("""
            update trading_sync_job set imported_fill_count = imported_fill_count + ?,
                imported_ledger_count = imported_ledger_count + ? where id = ?
            """, fills, ledger, jobId);
    }

    public void completeJob(UUID jobId, long connectionId) {
        jdbc.update("""
            update trading_sync_job set status = 'COMPLETED', error_code = null,
                completed_at = current_timestamp where id = ?
            """, jobId);
        jdbc.update("""
            update trading_exchange_connection set last_synced_at = current_timestamp, status = 'ACTIVE',
                updated_at = current_timestamp where id = ?
            """, connectionId);
    }

    public void failJob(UUID jobId, String code) {
        jdbc.update("""
            update trading_sync_job set status = 'FAILED', error_code = ?, completed_at = current_timestamp where id = ?
            """, code, jobId);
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
        for (ImportedFill fill : fills) {
            Optional<Long> symbolId = resolveMarketSymbolId(fill.symbol());
            if (symbolId.isEmpty()) continue;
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
        return imported;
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

    @Transactional
    public void replaceEpisodes(long connectionId, List<EpisodeDraft> episodes, Map<Integer, BigDecimal> funding) {
        for (int index = 0; index < episodes.size(); index++) {
            EpisodeDraft episode = episodes.get(index);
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
                    outcome, reconstruction_version, created_at, updated_at
                ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, 1,
                    current_timestamp, current_timestamp)
                on conflict (connection_id, opening_fill_id, position_key, direction) do update set
                    status = excluded.status, closed_at = excluded.closed_at,
                    entry_quantity = excluded.entry_quantity, exit_quantity = excluded.exit_quantity,
                    realized_pnl = excluded.realized_pnl, commission = excluded.commission,
                    funding_fee = excluded.funding_fee, net_pnl = excluded.net_pnl,
                    funding_allocation_status = excluded.funding_allocation_status,
                    pnl_asset = excluded.pnl_asset, commission_by_asset = excluded.commission_by_asset,
                    financials_complete = excluded.financials_complete, outcome = excluded.outcome,
                    reconstruction_version = excluded.reconstruction_version, updated_at = current_timestamp
                returning id
                """, Long.class, connectionId, episode.marketSymbolId(), openingFillId,
                episode.positionKey(), episode.direction(), episode.closedAt() == null ? "OPEN" : "CLOSED",
                Timestamp.from(episode.openedAt()), episode.closedAt() == null ? null : Timestamp.from(episode.closedAt()),
                episode.entryQuantity(), episode.exitQuantity(), episode.realizedPnl(), settlementCommission,
                fundingFee, net, fundingFee.signum() == 0 ? "NONE" : "ALLOCATED", pnlAsset,
                commissionJson(commissions), complete, outcome);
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

    public List<LedgerRecord> findFundingEvents(long connectionId) {
        return jdbc.query("""
            select symbol, amount, occurred_at from trading_ledger_event
            where connection_id = ? and event_type = 'FUNDING_FEE' order by occurred_at, id
            """, (rs, row) -> new LedgerRecord(rs.getString("symbol"), rs.getBigDecimal("amount"),
                instant(rs, "occurred_at")), connectionId);
    }

    public void updateMemo(long connectionId, long episodeId, String memo) {
        int changed = jdbc.update("""
            update trading_position_episode set memo = ?, updated_at = current_timestamp
            where id = ? and connection_id = ?
            """, memo, episodeId, connectionId);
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
        sql.append(" order by e.opened_at desc, e.id desc limit ?");
        args.add(limit);
        return jdbc.query(sql.toString(), (rs, row) -> episode(rs), args.toArray());
    }

    public long countEpisodes(
        long connectionId,
        Instant from,
        Instant to,
        String symbol,
        String positionSide,
        String outcome
    ) {
        StringBuilder sql = new StringBuilder("""
            select count(*) from trading_position_episode e
            join market_symbol s on s.id = e.market_symbol_id
            where e.connection_id = ?
            """);
        List<Object> args = new ArrayList<>(List.of(connectionId));
        appendEpisodeRange(sql, args, from, to);
        appendEpisodeFilters(sql, args, symbol, positionSide, outcome);
        Long value = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return value == null ? 0L : value;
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
        StringBuilder sql = new StringBuilder(EPISODE_SELECT);
        sql.append(" where e.connection_id = ?");
        List<Object> args = new ArrayList<>(List.of(connectionId));
        appendEpisodeRange(sql, args, from, to);
        appendEpisodeFilters(sql, args, symbol, positionSide, outcome);
        sql.append(" order by e.opened_at desc, e.id desc limit ? offset ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), (rs, row) -> episode(rs), args.toArray());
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
                BigDecimal.ZERO, BigDecimal.ZERO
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
                rs.getBigDecimal("funding_fee"), BigDecimal.ZERO
            ), connectionId, Timestamp.from(from), Timestamp.from(to));
    }

    public List<DailyFinancialRecord> dailyTransfers(long connectionId, Instant from, Instant to) {
        return jdbc.query("""
            select date_trunc('day', occurred_at) trading_day, sum(amount) transfer
            from trading_ledger_event
            where connection_id = ? and event_type = 'FUTURES_WALLET_TRANSFER'
              and occurred_at >= ? and occurred_at < ?
            group by date_trunc('day', occurred_at) order by trading_day
            """, (rs, row) -> new DailyFinancialRecord(
                instant(rs, "trading_day"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                rs.getBigDecimal("transfer")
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
            rs.getString("funding_allocation_status"), rs.getString("outcome"), rs.getString("memo")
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
        String outcome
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

    public record SyncJobRecord(
        UUID id, String type, String status, Instant from, Instant to, int importedFills,
        int importedLedgerEvents, String errorCode, Instant createdAt, Instant startedAt, Instant completedAt
    ) {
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

    public record LedgerRecord(String symbol, BigDecimal amount, Instant occurredAt) {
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
        String fundingAllocationStatus, String outcome, String memo
    ) {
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
        Instant day, BigDecimal realizedPnl, BigDecimal commission, BigDecimal fundingFee, BigDecimal transfer
    ) {
    }
}
