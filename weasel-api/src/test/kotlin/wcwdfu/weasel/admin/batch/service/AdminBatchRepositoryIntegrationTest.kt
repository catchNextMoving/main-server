package wcwdfu.weasel.admin.batch.service

import kotlin.math.abs
import java.util.UUID
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecution
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTargetStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType
import wcwdfu.weasel.market.collection.domain.DailyMarketDataTargetSelectionReason
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionTargetRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolLifecycleEventRepository

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.assertj.core.api.iterable.ThrowingExtractor
import org.assertj.core.groups.Tuple
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.market.collection.domain.*
import wcwdfu.weasel.market.collection.infra.*
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatusHistory
import wcwdfu.weasel.market.symbol.infra.AdminMarketSymbolLifecycleRepository
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository
import wcwdfu.weasel.market.symbol.infra.MarketSymbolStatusHistoryRepository
import java.sql.ResultSet
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.*

@Tag("medium")
@SpringBootTest
@Transactional
class AdminBatchRepositoryIntegrationTest @Autowired constructor(
    private val runRepository: DailyMarketDataRunRepository,
    private val symbolRunRepository: DailyMarketDataSymbolRunRepository,
    private val lifecycleEventRepository: DailyMarketDataSymbolLifecycleEventRepository,
    private val batchExecutionRepository: DailyMarketDataBatchExecutionRepository,
    private val batchExecutionTargetRepository: DailyMarketDataBatchExecutionTargetRepository,
    private val symbolRepository: MarketSymbolRepository,
    private val statusHistoryRepository: MarketSymbolStatusHistoryRepository,
    private val lifecycleRepository: AdminMarketSymbolLifecycleRepository,
    private val jdbcTemplate: JdbcTemplate,
    private val namedJdbcTemplate: NamedParameterJdbcTemplate
) {
    @Test
    fun activeBatchExecutionsCanBeLockedByStatus() {
        val suffix = suffix()
        val execution: DailyMarketDataBatchExecution =
            batchExecutionRepository.saveAndFlush<DailyMarketDataBatchExecution>(
                execution(
                    7000000L + java.lang.Integer.toUnsignedLong(suffix.hashCode()),
                    "admin-active-lock-" + suffix,
                    Instant.parse("2026-08-17T00:00:00Z")
                )
            )

        val activeExecutions = batchExecutionRepository.findAllActiveForUpdate(
            DailyMarketDataBatchExecutionStatus.activeStatuses()
        )

        Assertions.assertThat<DailyMarketDataBatchExecution?>(activeExecutions)
            .extracting<Long?, RuntimeException?>(ThrowingExtractor { obj: DailyMarketDataBatchExecution -> obj.id })
            .contains(execution.id)
    }

    @Test
    fun symbolRunSearchAcceptsBlankQueryWithoutPostgresLowerByteaFailure() {
        val suffix = suffix()
        val run: DailyMarketDataRun = runRepository.saveAndFlush<DailyMarketDataRun>(
            wcwdfu.weasel.market.collection.domain.DailyMarketDataRun(
                LocalDate.of(2026, 8, 15),
                "admin-query-" + suffix,
                3,
                6,
                3,
                3
            )
        )
        val symbol: MarketSymbol = symbolRepository.saveAndFlush<MarketSymbol>(
            symbol(
                suffix,
                "query",
                "crypto",
                "BINANCE",
                wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.TRADING,
                Instant.parse("2026-08-14T00:00:00Z")
            )
        )
        val symbolRun: DailyMarketDataSymbolRun = symbolRunRepository.saveAndFlush<DailyMarketDataSymbolRun>(
            DailyMarketDataSymbolRun(run, symbol, 3)
        )

        val result: Page<DailyMarketDataSymbolRun> = symbolRunRepository.searchAdminRuns(
            run.id,
            null,
            null,
            null,
            "",
            PageRequest.of(0, 20)
        )

        Assertions.assertThat<DailyMarketDataSymbolRun?>(result.getContent())
            .extracting<Long?, RuntimeException?>(ThrowingExtractor { obj: DailyMarketDataSymbolRun -> obj.id })
            .containsExactly(symbolRun.id)

        val unfinished: Page<DailyMarketDataSymbolRun> = symbolRunRepository.searchAdminRuns(
            run.id, null, "UNFINISHED", null, "", PageRequest.of(0, 20)
        )
        Assertions.assertThat(unfinished.getTotalElements()).isEqualTo(1)

        ReflectionTestUtils.setField(symbolRun, "status", DailyMarketDataRunStatus.COMPLETED)
        symbolRunRepository.flush()
        val completedExcluded: Page<DailyMarketDataSymbolRun> = symbolRunRepository.searchAdminRuns(
            run.id, null, "UNFINISHED", null, "", PageRequest.of(0, 20)
        )
        Assertions.assertThat(completedExcluded.getTotalElements()).isZero()
    }

    @Test
    fun lifecycleEventUsesStoredTargetDayInsteadOfOccurredAtCalendarDate() {
        val suffix = suffix()
        val targetDay = LocalDate.of(2026, 8, 16)
        val run: DailyMarketDataRun = runRepository.saveAndFlush<DailyMarketDataRun>(
            wcwdfu.weasel.market.collection.domain.DailyMarketDataRun(
                targetDay, "admin-event-" + suffix, 3, 6, 3, 3
            )
        )
        val symbol: MarketSymbol = symbolRepository.saveAndFlush<MarketSymbol>(
            symbol(
                suffix, "event", "crypto", "BINANCE", wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.TRADING,
                Instant.parse("2026-08-17T00:30:00Z")
            )
        )
        val event: DailyMarketDataSymbolLifecycleEvent =
            lifecycleEventRepository.saveAndFlush<DailyMarketDataSymbolLifecycleEvent>(
                wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent(
                    wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType.NEW,
                    run,
                    symbol,
                    Instant.parse("2026-08-17T00:30:00Z"),
                    null
                )
            )

        val storedDayResult: Page<DailyMarketDataSymbolLifecycleEvent> = lifecycleEventRepository.findAdminEvents(
            targetDay, null, PageRequest.of(0, 20)
        )
        val occurredDayResult: Page<DailyMarketDataSymbolLifecycleEvent> = lifecycleEventRepository.findAdminEvents(
            LocalDate.of(2026, 8, 17), null, PageRequest.of(0, 20)
        )

        Assertions.assertThat<DailyMarketDataSymbolLifecycleEvent?>(storedDayResult.getContent())
            .extracting<Long?, RuntimeException?>(ThrowingExtractor { obj: DailyMarketDataSymbolLifecycleEvent -> obj.id })
            .containsExactly(event.id)
        Assertions.assertThat<DailyMarketDataSymbolLifecycleEvent?>(occurredDayResult).isEmpty()
        Assertions.assertThat(event.dailyRun!!.id).isEqualTo(run.id)
    }

    @Test
    fun latestRunTargetDurationUsesTheMostRecentExecutionWithoutPerRunQueries() {
        val suffix = suffix()
        val targetDay = LocalDate.of(2026, 8, 16)
        val scopeKey = "admin-duration-" + suffix
        val run: DailyMarketDataRun = runRepository.saveAndFlush<DailyMarketDataRun>(
            wcwdfu.weasel.market.collection.domain.DailyMarketDataRun(
                targetDay, scopeKey, 3, 6, 3, 3
            )
        )
        var olderExecution = execution(
            8000000L + abs(suffix.hashCode()),
            scopeKey,
            Instant.parse("2026-08-17T00:00:00Z")
        )
        var latestExecution = execution(
            9000000L + abs(suffix.hashCode()),
            scopeKey,
            Instant.parse("2026-08-17T04:00:00Z")
        )
        olderExecution = batchExecutionRepository.saveAndFlush<DailyMarketDataBatchExecution>(
            olderExecution
        )
        latestExecution = batchExecutionRepository.saveAndFlush<DailyMarketDataBatchExecution>(
            latestExecution
        )
        batchExecutionTargetRepository.saveAndFlush<DailyMarketDataBatchExecutionTarget>(
            completedTarget(
                olderExecution,
                run,
                Instant.parse("2026-08-17T00:01:00Z"),
                Instant.parse("2026-08-17T00:11:00Z")
            )
        )
        batchExecutionTargetRepository.saveAndFlush<DailyMarketDataBatchExecutionTarget>(
            completedTarget(
                latestExecution,
                run,
                Instant.parse("2026-08-17T04:01:00Z"),
                Instant.parse("2026-08-17T04:12:45Z")
            )
        )

        val durations = batchExecutionTargetRepository.findLatestRunTargetDurations(java.util.List.of<Long>(run.id))

        Assertions.assertThat<DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration?>(durations)
            .singleElement().satisfies(
                ThrowingConsumer { duration: DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration? ->
                    Assertions.assertThat(duration!!.runId).isEqualTo(run.id)
                    Assertions.assertThat(duration.durationMs).isEqualTo(705000L)
                })
    }

    @Test
    fun lifecycleEventsCanBeQueriedAndCountedAcrossAllTargetDaysInLatestOrder() {
        val beforeNewCount = eventCount(
            lifecycleEventRepository.countAllByEventType(),
            DailyMarketDataSymbolLifecycleEventType.NEW
        )
        val suffix = suffix()
        val olderRun: DailyMarketDataRun = runRepository.saveAndFlush<DailyMarketDataRun>(
            wcwdfu.weasel.market.collection.domain.DailyMarketDataRun(
                LocalDate.of(2026, 8, 15), "admin-global-old-" + suffix, 3, 6, 3, 3
            )
        )
        val latestRun: DailyMarketDataRun = runRepository.saveAndFlush<DailyMarketDataRun>(
            wcwdfu.weasel.market.collection.domain.DailyMarketDataRun(
                LocalDate.of(2026, 8, 16), "admin-global-new-" + suffix, 3, 6, 3, 3
            )
        )
        val olderSymbol: MarketSymbol = symbolRepository.saveAndFlush<MarketSymbol>(
            symbol(
                suffix,
                "global-old",
                "crypto",
                "BINANCE",
                wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.TRADING,
                Instant.parse("2026-08-17T00:30:00Z")
            )
        )
        val latestSymbol: MarketSymbol = symbolRepository.saveAndFlush<MarketSymbol>(
            symbol(
                suffix,
                "global-new",
                "crypto",
                "BINANCE",
                wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.TRADING,
                Instant.parse("2026-08-17T00:30:00Z")
            )
        )
        val olderEvent: DailyMarketDataSymbolLifecycleEvent =
            lifecycleEventRepository.saveAndFlush<DailyMarketDataSymbolLifecycleEvent>(
                wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent(
                    wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType.NEW,
                    olderRun,
                    olderSymbol,
                    Instant.parse("2099-08-17T00:30:00Z"),
                    null
                )
            )
        val latestEvent: DailyMarketDataSymbolLifecycleEvent =
            lifecycleEventRepository.saveAndFlush<DailyMarketDataSymbolLifecycleEvent>(
                wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent(
                    wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType.NEW,
                    latestRun,
                    latestSymbol,
                    Instant.parse("2099-08-17T01:30:00Z"),
                    null
                )
            )

        val page: Page<DailyMarketDataSymbolLifecycleEvent> = lifecycleEventRepository.findAllAdminEvents(
            DailyMarketDataSymbolLifecycleEventType.NEW,
            PageRequest.of(0, 20)
        )
        val afterNewCount = eventCount(
            lifecycleEventRepository.countAllByEventType(),
            DailyMarketDataSymbolLifecycleEventType.NEW
        )

        Assertions.assertThat<DailyMarketDataSymbolLifecycleEvent?>(page.getContent())
            .extracting<Long?, RuntimeException?>(ThrowingExtractor { obj: DailyMarketDataSymbolLifecycleEvent -> obj.id })
            .startsWith(latestEvent.id, olderEvent.id)
        Assertions.assertThat(afterNewCount).isEqualTo(beforeNewCount + 2)
        Assertions.assertThat(page.getContent().get(0).targetDay).isEqualTo(LocalDate.of(2026, 8, 16))
        Assertions.assertThat(page.getContent().get(0).dailyRun!!.id).isEqualTo(latestRun.id)
    }

    @Test
    fun lifecycleEventIndexesMatchAllAndEventTypeAdminFilters() {
        val suffix = suffix()
        val targetDay = LocalDate.of(2026, 8, 16)
        val run: DailyMarketDataRun = runRepository.saveAndFlush<DailyMarketDataRun>(
            wcwdfu.weasel.market.collection.domain.DailyMarketDataRun(
                targetDay, "admin-event-plan-" + suffix, 3, 6, 3, 3
            )
        )
        val symbol: MarketSymbol = symbolRepository.saveAndFlush<MarketSymbol>(
            symbol(
                suffix,
                "event-plan",
                "crypto",
                "BINANCE",
                wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.TRADING,
                Instant.parse("2026-08-17T00:30:00Z")
            )
        )
        lifecycleEventRepository.saveAndFlush<DailyMarketDataSymbolLifecycleEvent>(
            DailyMarketDataSymbolLifecycleEvent(
                DailyMarketDataSymbolLifecycleEventType.NEW,
                run,
                symbol,
                Instant.parse("2026-08-17T00:30:00Z"),
                null
            )
        )

        jdbcTemplate.execute("set local enable_seqscan = off")
        val allPlan = explain(
            """select id
from daily_market_symbol_lifecycle_event
where target_day = ?
order by occurred_at desc, id desc
limit 20""",
            targetDay
        )
        val typedPlan = explain(
            """select id
from daily_market_symbol_lifecycle_event
where target_day = ? and event_type = 'NEW'
order by occurred_at desc, id desc
limit 20""",
            targetDay
        )
        val globalPlan = explain(
            """select id
from daily_market_symbol_lifecycle_event
order by occurred_at desc, id desc
limit 20"""
        )
        val globalTypedPlan = explain(
            """select id
from daily_market_symbol_lifecycle_event
where event_type = 'NEW'
order by occurred_at desc, id desc
limit 20"""
        )

        Assertions.assertThat(allPlan).contains("idx_daily_market_symbol_lifecycle_event_target_occurred")
        Assertions.assertThat(typedPlan)
            .containsAnyOf(
                "idx_daily_market_symbol_lifecycle_event_target_type_occurred",
                "idx_daily_market_symbol_lifecycle_event_type_occurred"
            )
        Assertions.assertThat(globalPlan).contains("idx_daily_market_symbol_lifecycle_event_occurred")
        Assertions.assertThat(globalTypedPlan)
            .contains("idx_daily_market_symbol_lifecycle_event_type_occurred")
    }

    @Test
    fun activeSymbolsIncludeAllCurrentHealthySymbolsAndExcludeOtherStates() {
        val suffix = suffix()
        val assetClass = "admin_test_" + suffix
        val exchange = "ADMIN_EXCHANGE_" + suffix.uppercase(Locale.getDefault())
        val active: MarketSymbol = symbolRepository.save<MarketSymbol>(
            symbol(
                suffix, "active", assetClass, exchange, wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.TRADING,
                Instant.parse("2026-08-13T00:00:00Z")
            )
        )
        val newlyObserved: MarketSymbol = symbolRepository.save<MarketSymbol>(
            symbol(
                suffix, "new", assetClass, exchange, wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.TRADING,
                Instant.parse("2026-08-15T00:00:00Z")
            )
        )
        var missingCandidate = symbol(
            suffix, "missing", assetClass, exchange, MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-13T00:00:00Z")
        )
        ReflectionTestUtils.setField(missingCandidate, "missingObservationCount", 1)
        missingCandidate = symbolRepository.save<MarketSymbol>(missingCandidate)
        val breakSymbol: MarketSymbol = symbolRepository.save<MarketSymbol>(
            symbol(
                suffix, "break", assetClass, exchange, wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.BREAK,
                Instant.parse("2026-08-13T00:00:00Z")
            )
        )
        val haltedSymbol: MarketSymbol = symbolRepository.save<MarketSymbol>(
            symbol(
                suffix, "halt", assetClass, exchange, wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.HALT,
                Instant.parse("2026-08-13T00:00:00Z")
            )
        )
        val pendingSymbol: MarketSymbol = symbolRepository.save<MarketSymbol>(
            symbol(
                suffix, "pending", assetClass, exchange, wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.UNKNOWN,
                Instant.parse("2026-08-13T00:00:00Z")
            )
        )
        val delisted: MarketSymbol = symbolRepository.save<MarketSymbol>(
            symbol(
                suffix,
                "delisted",
                assetClass,
                exchange,
                wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.DELISTED,
                Instant.parse("2026-08-13T00:00:00Z")
            )
        )
        symbolRepository.flush()

        val result: Page<AdminMarketSymbolLifecycleRepository.LifecycleItem> = lifecycleRepository.findCurrent(
            assetClass,
            exchange,
            "ACTIVE",
            PageRequest.of(0, 20)
        )

        Assertions.assertThat<AdminMarketSymbolLifecycleRepository.LifecycleItem?>(result.getContent())
            .extracting<Long?, RuntimeException?>(
                AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId
            )
            .containsExactlyInAnyOrder(active.id, newlyObserved.id)
            .doesNotContain(
                missingCandidate.id,
                breakSymbol.id,
                haltedSymbol.id,
                pendingSymbol.id,
                delisted.id
            )

        val notTrading: Page<AdminMarketSymbolLifecycleRepository.LifecycleItem> = lifecycleRepository.findCurrent(
            assetClass,
            exchange,
            "NOT_TRADING",
            PageRequest.of(0, 20)
        )
        Assertions.assertThat<AdminMarketSymbolLifecycleRepository.LifecycleItem?>(notTrading.getContent())
            .extracting<Long?, RuntimeException?>(AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId)
            .containsExactlyInAnyOrder(breakSymbol.id, haltedSymbol.id, pendingSymbol.id)

        val counts = lifecycleRepository.countCurrentByCategory(assetClass, exchange)
        Assertions.assertThat(counts.activeSymbolCount).isEqualTo(2)
        Assertions.assertThat(counts.notTradingSymbolCount).isEqualTo(3)
        Assertions.assertThat(counts.unsupportedCandidateCount).isEqualTo(1)
        Assertions.assertThat(counts.unsupportedCompletedCount).isEqualTo(1)
    }

    @Test
    fun allLifecycleItemsAreCombinedPagedAndCarryConcreteCategories() {
        val suffix = suffix()
        val assetClass = "admin_all_" + suffix
        val exchange = "ADMIN_ALL_" + suffix.uppercase(Locale.getDefault())
        val newlyObserved: MarketSymbol = symbolRepository.save<MarketSymbol>(
            symbol(
                suffix, "all-new", assetClass, exchange, wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.TRADING,
                Instant.parse("2026-08-15T00:00:00Z")
            )
        )
        val active: MarketSymbol = symbolRepository.save<MarketSymbol>(
            symbol(
                suffix,
                "all-active",
                assetClass,
                exchange,
                wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.TRADING,
                Instant.parse("2026-08-13T00:00:00Z")
            )
        )
        val notTrading: MarketSymbol = symbolRepository.save<MarketSymbol>(
            symbol(
                suffix, "all-break", assetClass, exchange, wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.BREAK,
                Instant.parse("2026-08-14T00:00:00Z")
            )
        )
        var candidate = symbol(
            suffix, "all-candidate", assetClass, exchange, MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-13T00:00:00Z")
        )
        ReflectionTestUtils.setField(candidate, "missingObservationCount", 2)
        candidate = symbolRepository.save<MarketSymbol>(candidate)
        val completed: MarketSymbol = symbolRepository.save<MarketSymbol>(
            symbol(
                suffix,
                "all-completed",
                assetClass,
                exchange,
                wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.DELISTED,
                Instant.parse("2026-08-13T00:00:00Z")
            )
        )
        symbolRepository.flush()
        statusHistoryRepository.saveAndFlush<MarketSymbolStatusHistory>(
            MarketSymbolStatusHistory(
                completed,
                MarketSymbolStatus.DELISTED,
                "MISSING_FROM_EXCHANGE_INFO",
                Instant.parse("2026-08-15T03:00:00Z")
            )
        )

        val result: Page<AdminMarketSymbolLifecycleRepository.LifecycleItem> = lifecycleRepository.findCurrent(
            assetClass,
            exchange,
            "ALL",
            PageRequest.of(0, 20)
        )

        Assertions.assertThat(result.getTotalElements()).isEqualTo(5)
        Assertions.assertThat<AdminMarketSymbolLifecycleRepository.LifecycleItem?>(result.getContent())
            .extracting<String?, RuntimeException?>(AdminMarketSymbolLifecycleRepository.LifecycleItem::lifecycleCategory)
            .containsExactly(
                "ACTIVE",
                "ACTIVE",
                "NOT_TRADING",
                "UNSUPPORTED_CANDIDATE",
                "UNSUPPORTED_COMPLETED"
            )
        Assertions.assertThat<AdminMarketSymbolLifecycleRepository.LifecycleItem?>(result.getContent())
            .extracting<Long?, RuntimeException?>(AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId)
            .containsExactly(
                newlyObserved.id,
                active.id,
                notTrading.id,
                candidate.id,
                completed.id
            )
        Assertions.assertThat(result.getContent().get(4).statusObservedAt)
            .isEqualTo(Instant.parse("2026-08-15T03:00:00Z"))
    }

    @Test
    fun lifecycleClassificationReturnsOneFinalCategoryPerSymbol() {
        val suffix = suffix()
        val assetClass = "admin_exclusive_" + suffix
        val exchange = "ADMIN_EXCLUSIVE_" + suffix.uppercase(Locale.getDefault())
        var newCandidate = symbol(
            suffix, "new-candidate", assetClass, exchange, MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-15T00:00:00Z")
        )
        ReflectionTestUtils.setField(newCandidate, "missingObservationCount", 1)
        newCandidate = symbolRepository.save<MarketSymbol>(newCandidate)
        val newCompleted: MarketSymbol = symbolRepository.save<MarketSymbol>(
            symbol(
                suffix,
                "new-completed",
                assetClass,
                exchange,
                wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.DELISTED,
                Instant.parse("2026-08-15T01:00:00Z")
            )
        )
        symbolRepository.flush()
        statusHistoryRepository.saveAndFlush<MarketSymbolStatusHistory>(
            MarketSymbolStatusHistory(
                newCompleted,
                MarketSymbolStatus.DELISTED,
                "MISSING_FROM_EXCHANGE_INFO",
                Instant.parse("2026-08-15T03:00:00Z")
            )
        )

        val result: Page<AdminMarketSymbolLifecycleRepository.LifecycleItem> = lifecycleRepository.findCurrent(
            assetClass,
            exchange,
            "ALL",
            PageRequest.of(0, 20)
        )

        Assertions.assertThat(result.getTotalElements()).isEqualTo(2)
        Assertions.assertThat<AdminMarketSymbolLifecycleRepository.LifecycleItem?>(result.getContent())
            .extracting(
                AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId,
                AdminMarketSymbolLifecycleRepository.LifecycleItem::lifecycleCategory
            )
            .containsExactlyInAnyOrder(
                Tuple.tuple(newCandidate.id, "UNSUPPORTED_CANDIDATE"),
                Tuple.tuple(newCompleted.id, "UNSUPPORTED_COMPLETED")
            )

        val candidates: Page<AdminMarketSymbolLifecycleRepository.LifecycleItem> = lifecycleRepository.findCurrent(
            assetClass,
            exchange,
            "UNSUPPORTED_CANDIDATE",
            PageRequest.of(0, 20)
        )
        val completed: Page<AdminMarketSymbolLifecycleRepository.LifecycleItem> = lifecycleRepository.findCurrent(
            assetClass,
            exchange,
            "UNSUPPORTED_COMPLETED",
            PageRequest.of(0, 20)
        )
        Assertions.assertThat<AdminMarketSymbolLifecycleRepository.LifecycleItem?>(candidates.getContent())
            .extracting<Long?, RuntimeException?>(AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId)
            .containsExactly(newCandidate.id)
        Assertions.assertThat<AdminMarketSymbolLifecycleRepository.LifecycleItem?>(completed.getContent())
            .extracting<Long?, RuntimeException?>(AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId)
            .containsExactly(newCompleted.id)
    }

    @Test
    fun lifecycleFilterIndexesAreUsableByPostgresExecutionPlans() {
        val suffix = suffix()
        val assetClass = "admin_plan_" + suffix
        val exchange = "ADMIN_PLAN_" + suffix.uppercase(Locale.getDefault())
        symbolRepository.save<MarketSymbol>(
            symbol(
                suffix, "plan-active", assetClass, exchange, MarketSymbolStatus.TRADING,
                Instant.parse("2026-08-13T00:00:00Z")
            )
        )
        val completed: MarketSymbol = symbolRepository.save<MarketSymbol>(
            symbol(
                suffix,
                "plan-completed",
                assetClass,
                exchange,
                wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus.DELISTED,
                Instant.parse("2026-08-13T00:00:00Z")
            )
        )
        symbolRepository.flush()
        statusHistoryRepository.saveAndFlush<MarketSymbolStatusHistory>(
            MarketSymbolStatusHistory(
                completed,
                MarketSymbolStatus.DELISTED,
                "MISSING_FROM_EXCHANGE_INFO",
                Instant.parse("2026-08-15T03:00:00Z")
            )
        )

        jdbcTemplate.execute("set local enable_seqscan = off")
        val activePlan = explain(
            """select id
from market_symbol
where asset_class = ?
  and exchange = ?
  and status = 'TRADING'
  and missing_observation_count = 0""",
            assetClass,
            exchange
        )
        val completedPlan = explain(
            """select history.market_symbol_id
from market_symbol_status_history history
join market_symbol symbol on symbol.id = history.market_symbol_id
where symbol.asset_class = ?
  and symbol.exchange = ?
  and history.status = 'DELISTED'
order by history.market_symbol_id, history.observed_at desc, history.id desc""",
            assetClass,
            exchange
        )

        Assertions.assertThat(activePlan).contains("idx_market_symbol_admin_lifecycle")
        Assertions.assertThat(completedPlan).contains("idx_market_symbol_status_history")

        val actualActivePlan = explainLifecycleQuery(
            "ACTIVE", assetClass, exchange
        )
        val actualCompletedPlan = explainLifecycleQuery(
            "UNSUPPORTED_COMPLETED", assetClass, exchange
        )
        Assertions.assertThat(actualActivePlan).contains("idx_market_symbol_admin_lifecycle")
        Assertions.assertThat(actualCompletedPlan).contains("idx_market_symbol_status_history")
    }

    private fun explain(sql: String?, vararg arguments: Any?): String {
        val plan: MutableList<String> = jdbcTemplate.queryForList<String>(
            "explain (analyze, buffers, format text) " + sql,
            String::class.java,
            *arguments
        ).map { requireNotNull(it) }.toMutableList()
        return java.lang.String.join(System.lineSeparator(), plan)
    }

    private fun explainLifecycleQuery(
        category: kotlin.String?,
        assetClass: kotlin.String?,
        exchange: kotlin.String?
    ): kotlin.String {
        val sql = ReflectionTestUtils.getField(
            AdminMarketSymbolLifecycleRepository::class.java,
            "FIND_ITEMS_SQL"
        ) as kotlin.String?
        Assertions.assertThat(sql).isNotNull()
        val parameters = MapSqlParameterSource()
            .addValue("assetClass", assetClass)
            .addValue("exchange", exchange)
            .addValue("category", category)
            .addValue("limit", 20)
            .addValue("offset", 0)
        val plan = namedJdbcTemplate.query<kotlin.String>(
            "explain (analyze, buffers, format text) " + sql,
            parameters,
            RowMapper { resultSet: ResultSet?, rowNumber: Int -> resultSet!!.getString(1) }
        )
        return java.lang.String.join(System.lineSeparator(), plan)
    }

    private fun execution(
        springBatchExecutionId: Long?,
        scopeKey: kotlin.String?,
        startedAt: Instant?
    ): DailyMarketDataBatchExecution {
        val execution = DailyMarketDataBatchExecution(
            springBatchExecutionId!!,
            scopeKey!!,
            startedAt!!
        )
        execution.refreshCurrentVisibility(startedAt, Duration.ofHours(2))
        return execution
    }

    private fun completedTarget(
        execution: DailyMarketDataBatchExecution?,
        run: DailyMarketDataRun,
        startedAt: Instant?,
        completedAt: Instant?
    ): DailyMarketDataBatchExecutionTarget {
        val target = DailyMarketDataBatchExecutionTarget(
            execution!!,
            run.targetDay!!,
            run,
            DailyMarketDataTargetSelectionReason.REQUESTED
        )
        target.start(startedAt!!)
        target.complete(run, DailyMarketDataBatchExecutionTargetStatus.COMPLETED, completedAt!!)
        return target
    }

    private fun eventCount(
        counts: MutableList<DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount>,
        eventType: DailyMarketDataSymbolLifecycleEventType?
    ): Long {
        return counts.stream()
            .filter { count: DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount? -> count!!.eventType == eventType }
            .mapToLong { it.count }
            .findFirst()
            .orElse(0L)
    }

    private fun symbol(
        suffix: kotlin.String?,
        label: kotlin.String,
        assetClass: kotlin.String?,
        exchange: kotlin.String?,
        status: MarketSymbolStatus,
        observedAt: Instant?
    ): MarketSymbol {
        val symbolCode: kotlin.String = ("ADM" + label + suffix).uppercase(Locale.getDefault())
        val symbol = MarketSymbol(
            "admin-" + label + "-" + suffix,
            symbolCode,
            symbolCode,
            assetClass,
            exchange,
            "SPOT",
            "spot_pair",
            "cash",
            "admin-test",
            "USDT",
            label.uppercase(Locale.getDefault()),
            "USDT",
            status
        )
        symbol.observeProviderState(
            label.uppercase(Locale.getDefault()),
            "USDT",
            status,
            status.name,
            null,
            null,
            observedAt
        )
        return symbol
    }

    private fun suffix(): kotlin.String { return UUID.randomUUID().toString().replace("-", "").substring(0, 8) }
}
