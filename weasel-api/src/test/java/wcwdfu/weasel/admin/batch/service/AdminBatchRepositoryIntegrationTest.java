package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecution;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTargetStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataTargetSelectionReason;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionTargetRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolLifecycleEventRepository;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatusHistory;
import wcwdfu.weasel.market.symbol.infra.AdminMarketSymbolLifecycleRepository;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolStatusHistoryRepository;

@Tag("medium")
@SpringBootTest
@Transactional
class AdminBatchRepositoryIntegrationTest {

    private final DailyMarketDataRunRepository runRepository;
    private final DailyMarketDataSymbolRunRepository symbolRunRepository;
    private final DailyMarketDataSymbolLifecycleEventRepository lifecycleEventRepository;
    private final DailyMarketDataBatchExecutionRepository batchExecutionRepository;
    private final DailyMarketDataBatchExecutionTargetRepository batchExecutionTargetRepository;
    private final MarketSymbolRepository symbolRepository;
    private final MarketSymbolStatusHistoryRepository statusHistoryRepository;
    private final AdminMarketSymbolLifecycleRepository lifecycleRepository;
    private final JdbcTemplate jdbcTemplate;
    private final NamedParameterJdbcTemplate namedJdbcTemplate;

    @Autowired
    AdminBatchRepositoryIntegrationTest(
        DailyMarketDataRunRepository runRepository,
        DailyMarketDataSymbolRunRepository symbolRunRepository,
        DailyMarketDataSymbolLifecycleEventRepository lifecycleEventRepository,
        DailyMarketDataBatchExecutionRepository batchExecutionRepository,
        DailyMarketDataBatchExecutionTargetRepository batchExecutionTargetRepository,
        MarketSymbolRepository symbolRepository,
        MarketSymbolStatusHistoryRepository statusHistoryRepository,
        AdminMarketSymbolLifecycleRepository lifecycleRepository,
        JdbcTemplate jdbcTemplate,
        NamedParameterJdbcTemplate namedJdbcTemplate
    ) {
        this.runRepository = runRepository;
        this.symbolRunRepository = symbolRunRepository;
        this.lifecycleEventRepository = lifecycleEventRepository;
        this.batchExecutionRepository = batchExecutionRepository;
        this.batchExecutionTargetRepository = batchExecutionTargetRepository;
        this.symbolRepository = symbolRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.lifecycleRepository = lifecycleRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.namedJdbcTemplate = namedJdbcTemplate;
    }

    @Test
    void activeBatchExecutionsCanBeLockedByStatus() {
        String suffix = suffix();
        DailyMarketDataBatchExecution execution = batchExecutionRepository.saveAndFlush(execution(
            7_000_000L + Integer.toUnsignedLong(suffix.hashCode()),
            "admin-active-lock-" + suffix,
            Instant.parse("2026-08-17T00:00:00Z")
        ));

        var activeExecutions = batchExecutionRepository.findAllActiveForUpdate(
            DailyMarketDataBatchExecutionStatus.activeStatuses()
        );

        assertThat(activeExecutions).extracting(DailyMarketDataBatchExecution::getId)
            .contains(execution.getId());
    }

    @Test
    void symbolRunSearchAcceptsBlankQueryWithoutPostgresLowerByteaFailure() {
        String suffix = suffix();
        DailyMarketDataRun run = runRepository.saveAndFlush(new DailyMarketDataRun(
            LocalDate.of(2026, 8, 15),
            "admin-query-" + suffix,
            3,
            6,
            3,
            3
        ));
        MarketSymbol symbol = symbolRepository.saveAndFlush(symbol(
            suffix,
            "query",
            "crypto",
            "BINANCE",
            MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-14T00:00:00Z")
        ));
        DailyMarketDataSymbolRun symbolRun = symbolRunRepository.saveAndFlush(
            new DailyMarketDataSymbolRun(run, symbol, 3)
        );

        var result = symbolRunRepository.searchAdminRuns(
            run.getId(),
            null,
            null,
            null,
            "",
            PageRequest.of(0, 20)
        );

        assertThat(result.getContent()).extracting(DailyMarketDataSymbolRun::getId)
            .containsExactly(symbolRun.getId());

        var unfinished = symbolRunRepository.searchAdminRuns(
            run.getId(), null, "UNFINISHED", null, "", PageRequest.of(0, 20)
        );
        assertThat(unfinished.getTotalElements()).isEqualTo(1);

        ReflectionTestUtils.setField(symbolRun, "status", DailyMarketDataRunStatus.COMPLETED);
        symbolRunRepository.flush();
        var completedExcluded = symbolRunRepository.searchAdminRuns(
            run.getId(), null, "UNFINISHED", null, "", PageRequest.of(0, 20)
        );
        assertThat(completedExcluded.getTotalElements()).isZero();
    }

    @Test
    void lifecycleEventUsesStoredTargetDayInsteadOfOccurredAtCalendarDate() {
        String suffix = suffix();
        LocalDate targetDay = LocalDate.of(2026, 8, 16);
        DailyMarketDataRun run = runRepository.saveAndFlush(new DailyMarketDataRun(
            targetDay, "admin-event-" + suffix, 3, 6, 3, 3
        ));
        MarketSymbol symbol = symbolRepository.saveAndFlush(symbol(
            suffix, "event", "crypto", "BINANCE", MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-17T00:30:00Z")
        ));
        DailyMarketDataSymbolLifecycleEvent event = lifecycleEventRepository.saveAndFlush(
            new DailyMarketDataSymbolLifecycleEvent(
                DailyMarketDataSymbolLifecycleEventType.NEW,
                run,
                symbol,
                Instant.parse("2026-08-17T00:30:00Z"),
                null
            )
        );

        var storedDayResult = lifecycleEventRepository.findAdminEvents(
            targetDay, null, PageRequest.of(0, 20)
        );
        var occurredDayResult = lifecycleEventRepository.findAdminEvents(
            LocalDate.of(2026, 8, 17), null, PageRequest.of(0, 20)
        );

        assertThat(storedDayResult.getContent())
            .extracting(DailyMarketDataSymbolLifecycleEvent::getId)
            .containsExactly(event.getId());
        assertThat(occurredDayResult).isEmpty();
        assertThat(event.getDailyRun().getId()).isEqualTo(run.getId());
    }

    @Test
    void latestRunTargetDurationUsesTheMostRecentExecutionWithoutPerRunQueries() {
        String suffix = suffix();
        LocalDate targetDay = LocalDate.of(2026, 8, 16);
        String scopeKey = "admin-duration-" + suffix;
        DailyMarketDataRun run = runRepository.saveAndFlush(new DailyMarketDataRun(
            targetDay, scopeKey, 3, 6, 3, 3
        ));
        DailyMarketDataBatchExecution olderExecution = execution(
            8_000_000L + Math.abs(suffix.hashCode()),
            scopeKey,
            Instant.parse("2026-08-17T00:00:00Z")
        );
        DailyMarketDataBatchExecution latestExecution = execution(
            9_000_000L + Math.abs(suffix.hashCode()),
            scopeKey,
            Instant.parse("2026-08-17T04:00:00Z")
        );
        olderExecution = batchExecutionRepository.saveAndFlush(olderExecution);
        latestExecution = batchExecutionRepository.saveAndFlush(latestExecution);
        batchExecutionTargetRepository.saveAndFlush(completedTarget(
            olderExecution,
            run,
            Instant.parse("2026-08-17T00:01:00Z"),
            Instant.parse("2026-08-17T00:11:00Z")
        ));
        batchExecutionTargetRepository.saveAndFlush(completedTarget(
            latestExecution,
            run,
            Instant.parse("2026-08-17T04:01:00Z"),
            Instant.parse("2026-08-17T04:12:45Z")
        ));

        var durations = batchExecutionTargetRepository.findLatestRunTargetDurations(List.of(run.getId()));

        assertThat(durations).singleElement().satisfies(duration -> {
            assertThat(duration.getRunId()).isEqualTo(run.getId());
            assertThat(duration.getDurationMs()).isEqualTo(705_000L);
        });
    }

    @Test
    void lifecycleEventsCanBeQueriedAndCountedAcrossAllTargetDaysInLatestOrder() {
        long beforeNewCount = eventCount(
            lifecycleEventRepository.countAllByEventType(),
            DailyMarketDataSymbolLifecycleEventType.NEW
        );
        String suffix = suffix();
        DailyMarketDataRun olderRun = runRepository.saveAndFlush(new DailyMarketDataRun(
            LocalDate.of(2026, 8, 15), "admin-global-old-" + suffix, 3, 6, 3, 3
        ));
        DailyMarketDataRun latestRun = runRepository.saveAndFlush(new DailyMarketDataRun(
            LocalDate.of(2026, 8, 16), "admin-global-new-" + suffix, 3, 6, 3, 3
        ));
        MarketSymbol olderSymbol = symbolRepository.saveAndFlush(symbol(
            suffix, "global-old", "crypto", "BINANCE", MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-17T00:30:00Z")
        ));
        MarketSymbol latestSymbol = symbolRepository.saveAndFlush(symbol(
            suffix, "global-new", "crypto", "BINANCE", MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-17T00:30:00Z")
        ));
        DailyMarketDataSymbolLifecycleEvent olderEvent = lifecycleEventRepository.saveAndFlush(
            new DailyMarketDataSymbolLifecycleEvent(
                DailyMarketDataSymbolLifecycleEventType.NEW,
                olderRun,
                olderSymbol,
                Instant.parse("2099-08-17T00:30:00Z"),
                null
            )
        );
        DailyMarketDataSymbolLifecycleEvent latestEvent = lifecycleEventRepository.saveAndFlush(
            new DailyMarketDataSymbolLifecycleEvent(
                DailyMarketDataSymbolLifecycleEventType.NEW,
                latestRun,
                latestSymbol,
                Instant.parse("2099-08-17T01:30:00Z"),
                null
            )
        );

        var page = lifecycleEventRepository.findAllAdminEvents(
            DailyMarketDataSymbolLifecycleEventType.NEW,
            PageRequest.of(0, 20)
        );
        long afterNewCount = eventCount(
            lifecycleEventRepository.countAllByEventType(),
            DailyMarketDataSymbolLifecycleEventType.NEW
        );

        assertThat(page.getContent())
            .extracting(DailyMarketDataSymbolLifecycleEvent::getId)
            .startsWith(latestEvent.getId(), olderEvent.getId());
        assertThat(afterNewCount).isEqualTo(beforeNewCount + 2);
        assertThat(page.getContent().get(0).getTargetDay()).isEqualTo(LocalDate.of(2026, 8, 16));
        assertThat(page.getContent().get(0).getDailyRun().getId()).isEqualTo(latestRun.getId());
    }

    @Test
    void lifecycleEventIndexesMatchAllAndEventTypeAdminFilters() {
        String suffix = suffix();
        LocalDate targetDay = LocalDate.of(2026, 8, 16);
        DailyMarketDataRun run = runRepository.saveAndFlush(new DailyMarketDataRun(
            targetDay, "admin-event-plan-" + suffix, 3, 6, 3, 3
        ));
        MarketSymbol symbol = symbolRepository.saveAndFlush(symbol(
            suffix, "event-plan", "crypto", "BINANCE", MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-17T00:30:00Z")
        ));
        lifecycleEventRepository.saveAndFlush(new DailyMarketDataSymbolLifecycleEvent(
            DailyMarketDataSymbolLifecycleEventType.NEW,
            run,
            symbol,
            Instant.parse("2026-08-17T00:30:00Z"),
            null
        ));

        jdbcTemplate.execute("set local enable_seqscan = off");
        String allPlan = explain(
            """
            select id
            from daily_market_symbol_lifecycle_event
            where target_day = ?
            order by occurred_at desc, id desc
            limit 20
            """,
            targetDay
        );
        String typedPlan = explain(
            """
            select id
            from daily_market_symbol_lifecycle_event
            where target_day = ? and event_type = 'NEW'
            order by occurred_at desc, id desc
            limit 20
            """,
            targetDay
        );
        String globalPlan = explain(
            """
            select id
            from daily_market_symbol_lifecycle_event
            order by occurred_at desc, id desc
            limit 20
            """
        );
        String globalTypedPlan = explain(
            """
            select id
            from daily_market_symbol_lifecycle_event
            where event_type = 'NEW'
            order by occurred_at desc, id desc
            limit 20
            """
        );

        assertThat(allPlan).contains("idx_daily_market_symbol_lifecycle_event_target_occurred");
        assertThat(typedPlan)
            .containsAnyOf(
                "idx_daily_market_symbol_lifecycle_event_target_type_occurred",
                "idx_daily_market_symbol_lifecycle_event_type_occurred"
            );
        assertThat(globalPlan).contains("idx_daily_market_symbol_lifecycle_event_occurred");
        assertThat(globalTypedPlan)
            .contains("idx_daily_market_symbol_lifecycle_event_type_occurred");
    }

    @Test
    void activeSymbolsIncludeAllCurrentHealthySymbolsAndExcludeOtherStates() {
        String suffix = suffix();
        String assetClass = "admin_test_" + suffix;
        String exchange = "ADMIN_EXCHANGE_" + suffix.toUpperCase();
        MarketSymbol active = symbolRepository.save(symbol(
            suffix, "active", assetClass, exchange, MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-13T00:00:00Z")
        ));
        MarketSymbol newlyObserved = symbolRepository.save(symbol(
            suffix, "new", assetClass, exchange, MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-15T00:00:00Z")
        ));
        MarketSymbol missingCandidate = symbol(
            suffix, "missing", assetClass, exchange, MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-13T00:00:00Z")
        );
        ReflectionTestUtils.setField(missingCandidate, "missingObservationCount", 1);
        missingCandidate = symbolRepository.save(missingCandidate);
        MarketSymbol breakSymbol = symbolRepository.save(symbol(
            suffix, "break", assetClass, exchange, MarketSymbolStatus.BREAK,
            Instant.parse("2026-08-13T00:00:00Z")
        ));
        MarketSymbol haltedSymbol = symbolRepository.save(symbol(
            suffix, "halt", assetClass, exchange, MarketSymbolStatus.HALT,
            Instant.parse("2026-08-13T00:00:00Z")
        ));
        MarketSymbol pendingSymbol = symbolRepository.save(symbol(
            suffix, "pending", assetClass, exchange, MarketSymbolStatus.UNKNOWN,
            Instant.parse("2026-08-13T00:00:00Z")
        ));
        MarketSymbol delisted = symbolRepository.save(symbol(
            suffix, "delisted", assetClass, exchange, MarketSymbolStatus.DELISTED,
            Instant.parse("2026-08-13T00:00:00Z")
        ));
        symbolRepository.flush();

        var result = lifecycleRepository.findCurrent(
            assetClass,
            exchange,
            "ACTIVE",
            PageRequest.of(0, 20)
        );

        assertThat(result.getContent()).extracting(AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId)
            .containsExactlyInAnyOrder(active.getId(), newlyObserved.getId())
            .doesNotContain(
                missingCandidate.getId(),
                breakSymbol.getId(),
                haltedSymbol.getId(),
                pendingSymbol.getId(),
                delisted.getId()
            );

        var notTrading = lifecycleRepository.findCurrent(
            assetClass,
            exchange,
            "NOT_TRADING",
            PageRequest.of(0, 20)
        );
        assertThat(notTrading.getContent())
            .extracting(AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId)
            .containsExactlyInAnyOrder(breakSymbol.getId(), haltedSymbol.getId(), pendingSymbol.getId());

        var counts = lifecycleRepository.countCurrentByCategory(assetClass, exchange);
        assertThat(counts.activeSymbolCount()).isEqualTo(2);
        assertThat(counts.notTradingSymbolCount()).isEqualTo(3);
        assertThat(counts.unsupportedCandidateCount()).isEqualTo(1);
        assertThat(counts.unsupportedCompletedCount()).isEqualTo(1);
    }

    @Test
    void allLifecycleItemsAreCombinedPagedAndCarryConcreteCategories() {
        String suffix = suffix();
        String assetClass = "admin_all_" + suffix;
        String exchange = "ADMIN_ALL_" + suffix.toUpperCase();
        MarketSymbol newlyObserved = symbolRepository.save(symbol(
            suffix, "all-new", assetClass, exchange, MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-15T00:00:00Z")
        ));
        MarketSymbol active = symbolRepository.save(symbol(
            suffix, "all-active", assetClass, exchange, MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-13T00:00:00Z")
        ));
        MarketSymbol notTrading = symbolRepository.save(symbol(
            suffix, "all-break", assetClass, exchange, MarketSymbolStatus.BREAK,
            Instant.parse("2026-08-14T00:00:00Z")
        ));
        MarketSymbol candidate = symbol(
            suffix, "all-candidate", assetClass, exchange, MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-13T00:00:00Z")
        );
        ReflectionTestUtils.setField(candidate, "missingObservationCount", 2);
        candidate = symbolRepository.save(candidate);
        MarketSymbol completed = symbolRepository.save(symbol(
            suffix, "all-completed", assetClass, exchange, MarketSymbolStatus.DELISTED,
            Instant.parse("2026-08-13T00:00:00Z")
        ));
        symbolRepository.flush();
        statusHistoryRepository.saveAndFlush(new MarketSymbolStatusHistory(
            completed,
            MarketSymbolStatus.DELISTED,
            "MISSING_FROM_EXCHANGE_INFO",
            Instant.parse("2026-08-15T03:00:00Z")
        ));

        var result = lifecycleRepository.findCurrent(
            assetClass,
            exchange,
            "ALL",
            PageRequest.of(0, 20)
        );

        assertThat(result.getTotalElements()).isEqualTo(5);
        assertThat(result.getContent())
            .extracting(AdminMarketSymbolLifecycleRepository.LifecycleItem::lifecycleCategory)
            .containsExactly(
                "ACTIVE",
                "ACTIVE",
                "NOT_TRADING",
                "UNSUPPORTED_CANDIDATE",
                "UNSUPPORTED_COMPLETED"
            );
        assertThat(result.getContent())
            .extracting(AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId)
            .containsExactly(
                newlyObserved.getId(),
                active.getId(),
                notTrading.getId(),
                candidate.getId(),
                completed.getId()
            );
        assertThat(result.getContent().get(4).statusObservedAt())
            .isEqualTo(Instant.parse("2026-08-15T03:00:00Z"));
    }

    @Test
    void lifecycleClassificationReturnsOneFinalCategoryPerSymbol() {
        String suffix = suffix();
        String assetClass = "admin_exclusive_" + suffix;
        String exchange = "ADMIN_EXCLUSIVE_" + suffix.toUpperCase();
        MarketSymbol newCandidate = symbol(
            suffix, "new-candidate", assetClass, exchange, MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-15T00:00:00Z")
        );
        ReflectionTestUtils.setField(newCandidate, "missingObservationCount", 1);
        newCandidate = symbolRepository.save(newCandidate);
        MarketSymbol newCompleted = symbolRepository.save(symbol(
            suffix, "new-completed", assetClass, exchange, MarketSymbolStatus.DELISTED,
            Instant.parse("2026-08-15T01:00:00Z")
        ));
        symbolRepository.flush();
        statusHistoryRepository.saveAndFlush(new MarketSymbolStatusHistory(
            newCompleted,
            MarketSymbolStatus.DELISTED,
            "MISSING_FROM_EXCHANGE_INFO",
            Instant.parse("2026-08-15T03:00:00Z")
        ));

        var result = lifecycleRepository.findCurrent(
            assetClass,
            exchange,
            "ALL",
            PageRequest.of(0, 20)
        );

        assertThat(result.getTotalElements()).isEqualTo(2);
        assertThat(result.getContent())
            .extracting(
                AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId,
                AdminMarketSymbolLifecycleRepository.LifecycleItem::lifecycleCategory
            )
            .containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple(newCandidate.getId(), "UNSUPPORTED_CANDIDATE"),
                org.assertj.core.groups.Tuple.tuple(newCompleted.getId(), "UNSUPPORTED_COMPLETED")
            );

        var candidates = lifecycleRepository.findCurrent(
            assetClass,
            exchange,
            "UNSUPPORTED_CANDIDATE",
            PageRequest.of(0, 20)
        );
        var completed = lifecycleRepository.findCurrent(
            assetClass,
            exchange,
            "UNSUPPORTED_COMPLETED",
            PageRequest.of(0, 20)
        );
        assertThat(candidates.getContent())
            .extracting(AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId)
            .containsExactly(newCandidate.getId());
        assertThat(completed.getContent())
            .extracting(AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId)
            .containsExactly(newCompleted.getId());
    }

    @Test
    void lifecycleFilterIndexesAreUsableByPostgresExecutionPlans() {
        String suffix = suffix();
        String assetClass = "admin_plan_" + suffix;
        String exchange = "ADMIN_PLAN_" + suffix.toUpperCase();
        symbolRepository.save(symbol(
            suffix, "plan-active", assetClass, exchange, MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-13T00:00:00Z")
        ));
        MarketSymbol completed = symbolRepository.save(symbol(
            suffix, "plan-completed", assetClass, exchange, MarketSymbolStatus.DELISTED,
            Instant.parse("2026-08-13T00:00:00Z")
        ));
        symbolRepository.flush();
        statusHistoryRepository.saveAndFlush(new MarketSymbolStatusHistory(
            completed,
            MarketSymbolStatus.DELISTED,
            "MISSING_FROM_EXCHANGE_INFO",
            Instant.parse("2026-08-15T03:00:00Z")
        ));

        jdbcTemplate.execute("set local enable_seqscan = off");
        String activePlan = explain(
            """
            select id
            from market_symbol
            where asset_class = ?
              and exchange = ?
              and status = 'TRADING'
              and missing_observation_count = 0
            """,
            assetClass,
            exchange
        );
        String completedPlan = explain(
            """
            select history.market_symbol_id
            from market_symbol_status_history history
            join market_symbol symbol on symbol.id = history.market_symbol_id
            where symbol.asset_class = ?
              and symbol.exchange = ?
              and history.status = 'DELISTED'
            order by history.market_symbol_id, history.observed_at desc, history.id desc
            """,
            assetClass,
            exchange
        );

        assertThat(activePlan).contains("idx_market_symbol_admin_lifecycle");
        assertThat(completedPlan).contains("idx_market_symbol_status_history");

        String actualActivePlan = explainLifecycleQuery(
            "ACTIVE", assetClass, exchange
        );
        String actualCompletedPlan = explainLifecycleQuery(
            "UNSUPPORTED_COMPLETED", assetClass, exchange
        );
        assertThat(actualActivePlan).contains("idx_market_symbol_admin_lifecycle");
        assertThat(actualCompletedPlan).contains("idx_market_symbol_status_history");
    }

    private String explain(String sql, Object... arguments) {
        List<String> plan = jdbcTemplate.queryForList(
            "explain (analyze, buffers, format text) " + sql,
            String.class,
            arguments
        );
        return String.join(System.lineSeparator(), plan);
    }

    private String explainLifecycleQuery(
        String category,
        String assetClass,
        String exchange
    ) {
        String sql = (String) ReflectionTestUtils.getField(
            AdminMarketSymbolLifecycleRepository.class,
            "FIND_ITEMS_SQL"
        );
        assertThat(sql).isNotNull();
        MapSqlParameterSource parameters = new MapSqlParameterSource()
            .addValue("assetClass", assetClass)
            .addValue("exchange", exchange)
            .addValue("category", category)
            .addValue("limit", 20)
            .addValue("offset", 0);
        List<String> plan = namedJdbcTemplate.query(
            "explain (analyze, buffers, format text) " + sql,
            parameters,
            (resultSet, rowNumber) -> resultSet.getString(1)
        );
        return String.join(System.lineSeparator(), plan);
    }

    private DailyMarketDataBatchExecution execution(
        Long springBatchExecutionId,
        String scopeKey,
        Instant startedAt
    ) {
        DailyMarketDataBatchExecution execution = new DailyMarketDataBatchExecution(
            springBatchExecutionId,
            scopeKey,
            startedAt
        );
        execution.refreshCurrentVisibility(startedAt, Duration.ofHours(2));
        return execution;
    }

    private DailyMarketDataBatchExecutionTarget completedTarget(
        DailyMarketDataBatchExecution execution,
        DailyMarketDataRun run,
        Instant startedAt,
        Instant completedAt
    ) {
        DailyMarketDataBatchExecutionTarget target = new DailyMarketDataBatchExecutionTarget(
            execution,
            run.getTargetDay(),
            run,
            DailyMarketDataTargetSelectionReason.REQUESTED
        );
        target.start(startedAt);
        target.complete(run, DailyMarketDataBatchExecutionTargetStatus.COMPLETED, completedAt);
        return target;
    }

    private long eventCount(
        List<DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount> counts,
        DailyMarketDataSymbolLifecycleEventType eventType
    ) {
        return counts.stream()
            .filter(count -> count.getEventType() == eventType)
            .mapToLong(DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount::getCount)
            .findFirst()
            .orElse(0L);
    }

    private MarketSymbol symbol(
        String suffix,
        String label,
        String assetClass,
        String exchange,
        MarketSymbolStatus status,
        Instant observedAt
    ) {
        String symbolCode = ("ADM" + label + suffix).toUpperCase();
        MarketSymbol symbol = new MarketSymbol(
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
            label.toUpperCase(),
            "USDT",
            status
        );
        symbol.observeProviderState(
            label.toUpperCase(),
            "USDT",
            status,
            status.name(),
            null,
            null,
            observedAt
        );
        return symbol;
    }

    private String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }
}
