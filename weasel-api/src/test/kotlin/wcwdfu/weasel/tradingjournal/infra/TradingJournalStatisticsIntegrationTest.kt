package wcwdfu.weasel.tradingjournal.infra

import com.zaxxer.hikari.HikariDataSource
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.*
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService
import wcwdfu.weasel.tradingjournal.service.TradingJournalQueryService
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

@Tag("medium")
class TradingJournalStatisticsIntegrationTest {
    @Test
    fun storageCountsAreCurrentAccountScopedAndFollowDeduplicationDeletionAndRollback() = withSchema { jdbc, repository ->
        assertThat(repository.findStoredCounts(1)).isEqualTo(StoredCountsRecord(0, 0))
        val at = Instant.parse("2025-12-01T00:00:00Z")
        val fills = mutableListOf(fill(1, at), fill(2, at))
        assertThat(repository.saveFills(1, fills)).isEqualTo(2)
        assertThat(repository.saveFills(1, fills)).isZero()
        repository.saveFills(2, mutableListOf(fill(1, at)))
        repository.saveLedgerEvents(1, mutableListOf(
            ImportedLedgerEvent(10, "FUNDING_FEE", "USDT", "BTCUSDT", BigDecimal.ONE, at.toEpochMilli()),
            ImportedLedgerEvent(11, "COMMISSION", "USDT", "BTCUSDT", BigDecimal.ONE.negate(), at.toEpochMilli())
        ))
        jdbc.update("""
            insert into trading_wallet_transaction(connection_id,direction,exchange_record_id,asset,amount,
                status_original,status_normalized,occurred_at,created_at,updated_at)
            values(1,'DEPOSIT','wallet-test','USDT',5,'SUCCESS','SUCCESS',?,now(),now())
        """.trimIndent(), Timestamp.from(at))
        assertThat(repository.findStoredCounts(1)).isEqualTo(StoredCountsRecord(2, 3))
        assertThat(repository.findStoredCounts(2)).isEqualTo(StoredCountsRecord(1, 0))
        val query = query(repository)
        assertThat(query.connection(1).storedFills).isEqualTo(2)
        assertThat(query.connection(1).storedFinancialEvents).isEqualTo(3)
        repository.disableConnection(1)
        assertThat(query.connection(1).storedFinancialEvents).isEqualTo(3)
        TransactionTemplate(DataSourceTransactionManager(jdbc.dataSource!!)).executeWithoutResult { tx ->
            jdbc.update("delete from trading_fill where connection_id=1")
            assertThat(repository.findStoredCounts(1).fills).isZero()
            tx.setRollbackOnly()
        }
        assertThat(repository.findStoredCounts(1).fills).isEqualTo(2)
        jdbc.update("delete from trading_fill where connection_id=1 and exchange_trade_id=1")
        jdbc.update("delete from trading_ledger_event where connection_id=1 and exchange_transaction_id=10")
        jdbc.update("delete from trading_wallet_transaction where connection_id=1")
        assertThat(repository.findStoredCounts(1)).isEqualTo(StoredCountsRecord(1, 1))
    }

    @Test
    fun statisticsUseNetPnlCloseTimeAndDirectionAcrossFullDaysAndExactBoundaries() = withSchema { jdbc, repository ->
        val from = Instant.parse("2025-12-01T15:00:00Z")
        val to = Instant.parse("2026-01-01T15:00:00Z")
        val middle = Instant.parse("2025-12-15T12:00:00Z")
        episode(jdbc, repository, 1, 1, "LONG", "BOTH", from, "1", hidden = true, important = true)
        episode(jdbc, repository, 1, 2, "LONG", "LONG", middle, "-2")
        episode(jdbc, repository, 1, 3, "SHORT", "BOTH", to.minusMillis(1), "-1", complete = false)
        episode(jdbc, repository, 1, 4, "SHORT", "SHORT", middle, "0")
        episode(jdbc, repository, 1, 5, "LONG", "BOTH", from.minusMillis(1), "1")
        episode(jdbc, repository, 1, 6, "SHORT", "BOTH", to, "1")
        episode(jdbc, repository, 1, 7, "LONG", "BOTH", null, "10")
        episode(jdbc, repository, 2, 1, "LONG", "BOTH", middle, "1")
        assertThat(repository.findClosedTradeStatistics(1, from, to)).containsExactlyInAnyOrder(
            ClosedTradeStatisticsRecord("LONG", 2, 1, 1, 0, 0), ClosedTradeStatisticsRecord("SHORT", 2, 0, 1, 1, 1)
        )
        val query = query(repository)
        val statistics = query.summary(1, from.toEpochMilli(), to.toEpochMilli()).tradeStatistics
        assertThat(statistics.total.tradeCount).isEqualTo(4)
        assertThat(statistics.total.winRate).isEqualByComparingTo("25.00")
        assertThat(statistics.total.incompleteFinancialTradeCount).isEqualTo(1)
        assertThat(statistics.longTrades.winRate).isEqualByComparingTo("50.00")
        assertThat(statistics.shortTrades.winRate).isEqualByComparingTo("0.00")
        assertThat(repository.findClosedTradeStatistics(1, to, to.plusSeconds(1)))
            .containsExactly(ClosedTradeStatisticsRecord("SHORT", 1, 1, 0, 0, 0))
        val empty = query.summary(1, to.plusSeconds(1).toEpochMilli(), to.plusSeconds(2).toEpochMilli()).tradeStatistics
        for (group in listOf(empty.total, empty.longTrades, empty.shortTrades)) {
            assertThat(group.tradeCount).isZero()
            assertThat(group.winRate).isNull()
        }
        jdbc.update("update trading_position_episode set net_pnl=3, outcome='PROFIT' where connection_id=1 and direction='LONG' and net_pnl=-2")
        assertThat(query.summary(1, from.toEpochMilli(), to.toEpochMilli()).tradeStatistics.total.winRate).isEqualByComparingTo("50.00")
        jdbc.update("delete from trading_position_episode where connection_id=1 and direction='SHORT' and net_pnl=0")
        val afterDelete = query.summary(1, from.toEpochMilli(), to.toEpochMilli()).tradeStatistics
        assertThat(afterDelete.total.tradeCount).isEqualTo(3)
        assertThat(afterDelete.total.winRate).isEqualByComparingTo("66.67")
    }

    private fun episode(jdbc: JdbcTemplate, repository: TradingJournalRepository, connectionId: Long, tradeId: Long,
        direction: String, positionKey: String, closedAt: Instant?, netPnl: String,
        hidden: Boolean = false, important: Boolean = false, complete: Boolean = true) {
        val opened = Instant.parse("2022-01-01T00:00:00Z")
        repository.saveFills(connectionId, mutableListOf(fill(tradeId, opened)))
        val fillId = jdbc.queryForObject("select id from trading_fill where connection_id=? and exchange_trade_id=?",
            Long::class.java, connectionId, tradeId)!!
        val net = BigDecimal(netPnl)
        val outcome = if (closedAt == null) null else if (net.signum() > 0) "PROFIT" else if (net.signum() < 0) "LOSS" else "BREAKEVEN"
        jdbc.update("""
            insert into trading_position_episode(connection_id,market_symbol_id,opening_fill_id,position_key,direction,status,
                opened_at,closed_at,entry_quantity,exit_quantity,realized_pnl,commission,funding_fee,funding_allocation_status,
                net_pnl,pnl_asset,commission_by_asset,financials_complete,outcome,hidden,important,reconstruction_version,created_at,updated_at)
            values(?,1,?,?,?,?,?, ?,1,1,10,?,0,'NONE',?,'USDT','{}'::jsonb,?,?,?,?,1,now(),now())
        """.trimIndent(), connectionId, fillId, positionKey, direction, if (closedAt == null) "OPEN" else "CLOSED",
            Timestamp.from(opened), closedAt?.let { Timestamp.from(it) }, BigDecimal.TEN.subtract(net), net, complete, outcome, hidden, important)
    }

    private fun fill(id: Long, at: Instant) = ImportedFill(id, id + 1000, "BTCUSDT", "BUY", "BOTH", BigDecimal("100"),
        BigDecimal.ONE, BigDecimal("100"), BigDecimal.ZERO, "USDT", BigDecimal.ZERO, at.toEpochMilli(), false)

    private fun query(repository: TradingJournalRepository): TradingJournalQueryService {
        val clock = Clock.fixed(Instant.parse("2026-01-02T00:00:00Z"), ZoneOffset.UTC)
        return TradingJournalQueryService(repository, ObjectMapper(), PositionEpisodeActionAggregator(),
            TradingJournalPolicyService(repository, clock), clock)
    }

    private fun withSchema(action: (JdbcTemplate, TradingJournalRepository) -> Unit) {
        val schema = "journal_statistics_it_" + UUID.randomUUID().toString().replace("-", "")
        val url = requireNotNull(System.getenv("TEST_DB_URL"))
        val username = requireNotNull(System.getenv("TEST_DB_USERNAME"))
        val password = requireNotNull(System.getenv("TEST_DB_PASSWORD"))
        val flyway = Flyway.configure().dataSource(url, username, password).schemas(schema).defaultSchema(schema)
            .locations("classpath:db/migration").cleanDisabled(false).load()
        try {
            flyway.migrate()
            HikariDataSource().use { pool ->
                pool.jdbcUrl = url + (if (url.contains('?')) "&" else "?") + "currentSchema=$schema"
                pool.username = username
                pool.password = password
                pool.maximumPoolSize = 2
                val jdbc = JdbcTemplate(pool)
                jdbc.execute("""
                    insert into user_account(id,google_sub,email,email_verified,nickname,name,status,role,last_login_at,created_at,updated_at)
                    values(1,'stat-a','stat-a@example.com',true,'stat-a','A','ACTIVE','USER',now(),now(),now()),
                          (2,'stat-b','stat-b@example.com',true,'stat-b','B','ACTIVE','USER',now(),now(),now());
                    insert into market_symbol(id,exchange,market_type,symbol,quote_asset,status,listing_id,display_name,asset_class,
                        instrument_type,product_form,created_at,updated_at,first_seen_at,last_seen_at)
                    values(1,'BINANCE','USD_M_FUTURES','BTCUSDT','USDT','TRADING','test-btc','BTC','crypto','perpetual_future','derivative',now(),now(),now(),now());
                """.trimIndent())
                val repository = TradingJournalRepository(jdbc)
                for (id in 1L..2L) repository.upsertConnection(id, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4), "stat-$id", "account-$id")
                action(jdbc, repository)
            }
        } finally { flyway.clean() }
    }
}
