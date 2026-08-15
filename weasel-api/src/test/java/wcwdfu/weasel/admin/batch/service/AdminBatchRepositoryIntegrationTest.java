package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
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
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatusHistory;
import wcwdfu.weasel.market.symbol.infra.AdminMarketSymbolLifecycleRepository;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolStatusHistoryRepository;

@SpringBootTest
@Transactional
class AdminBatchRepositoryIntegrationTest {

    private final DailyMarketDataRunRepository runRepository;
    private final DailyMarketDataSymbolRunRepository symbolRunRepository;
    private final MarketSymbolRepository symbolRepository;
    private final MarketSymbolStatusHistoryRepository statusHistoryRepository;
    private final AdminMarketSymbolLifecycleRepository lifecycleRepository;
    private final JdbcTemplate jdbcTemplate;
    private final NamedParameterJdbcTemplate namedJdbcTemplate;

    @Autowired
    AdminBatchRepositoryIntegrationTest(
        DailyMarketDataRunRepository runRepository,
        DailyMarketDataSymbolRunRepository symbolRunRepository,
        MarketSymbolRepository symbolRepository,
        MarketSymbolStatusHistoryRepository statusHistoryRepository,
        AdminMarketSymbolLifecycleRepository lifecycleRepository,
        JdbcTemplate jdbcTemplate,
        NamedParameterJdbcTemplate namedJdbcTemplate
    ) {
        this.runRepository = runRepository;
        this.symbolRunRepository = symbolRunRepository;
        this.symbolRepository = symbolRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.lifecycleRepository = lifecycleRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.namedJdbcTemplate = namedJdbcTemplate;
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
            "",
            PageRequest.of(0, 20)
        );

        assertThat(result.getContent()).extracting(DailyMarketDataSymbolRun::getId)
            .containsExactly(symbolRun.getId());
    }

    @Test
    void activeSymbolsExcludeSelectedDayNewMissingCandidatesAndDelistedSymbols() {
        String suffix = suffix();
        String assetClass = "admin_test_" + suffix;
        String exchange = "ADMIN_EXCHANGE_" + suffix.toUpperCase();
        Instant observedStart = Instant.parse("2026-08-14T15:00:00Z");
        Instant observedEnd = Instant.parse("2026-08-15T15:00:00Z");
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
        MarketSymbol delisted = symbolRepository.save(symbol(
            suffix, "delisted", assetClass, exchange, MarketSymbolStatus.DELISTED,
            Instant.parse("2026-08-13T00:00:00Z")
        ));
        symbolRepository.flush();

        var result = lifecycleRepository.findAll(
            assetClass,
            exchange,
            "ACTIVE",
            observedStart,
            observedEnd,
            PageRequest.of(0, 20)
        );

        assertThat(result.getContent()).extracting(AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId)
            .containsExactly(active.getId())
            .doesNotContain(newlyObserved.getId(), missingCandidate.getId(), delisted.getId());
    }

    @Test
    void allLifecycleItemsAreCombinedPagedAndCarryConcreteCategories() {
        String suffix = suffix();
        String assetClass = "admin_all_" + suffix;
        String exchange = "ADMIN_ALL_" + suffix.toUpperCase();
        Instant observedStart = Instant.parse("2026-08-14T15:00:00Z");
        Instant observedEnd = Instant.parse("2026-08-15T15:00:00Z");
        MarketSymbol newlyObserved = symbolRepository.save(symbol(
            suffix, "all-new", assetClass, exchange, MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-15T00:00:00Z")
        ));
        MarketSymbol active = symbolRepository.save(symbol(
            suffix, "all-active", assetClass, exchange, MarketSymbolStatus.TRADING,
            Instant.parse("2026-08-13T00:00:00Z")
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

        var result = lifecycleRepository.findAll(
            assetClass,
            exchange,
            "ALL",
            observedStart,
            observedEnd,
            PageRequest.of(0, 20)
        );

        assertThat(result.getTotalElements()).isEqualTo(4);
        assertThat(result.getContent())
            .extracting(AdminMarketSymbolLifecycleRepository.LifecycleItem::lifecycleCategory)
            .containsExactly(
                "NEW",
                "ACTIVE",
                "UNSUPPORTED_CANDIDATE",
                "UNSUPPORTED_COMPLETED"
            );
        assertThat(result.getContent())
            .extracting(AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId)
            .containsExactly(
                newlyObserved.getId(),
                active.getId(),
                candidate.getId(),
                completed.getId()
            );
        assertThat(result.getContent().get(3).statusObservedAt())
            .isEqualTo(Instant.parse("2026-08-15T03:00:00Z"));
    }

    @Test
    void lifecycleClassificationReturnsOneFinalCategoryPerSymbol() {
        String suffix = suffix();
        String assetClass = "admin_exclusive_" + suffix;
        String exchange = "ADMIN_EXCLUSIVE_" + suffix.toUpperCase();
        Instant observedStart = Instant.parse("2026-08-14T15:00:00Z");
        Instant observedEnd = Instant.parse("2026-08-15T15:00:00Z");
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

        var result = lifecycleRepository.findAll(
            assetClass,
            exchange,
            "ALL",
            observedStart,
            observedEnd,
            PageRequest.of(0, 20)
        );

        assertThat(result.getTotalElements()).isEqualTo(2);
        assertThat(result.getContent())
            .extracting(
                AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId,
                AdminMarketSymbolLifecycleRepository.LifecycleItem::lifecycleCategory
            )
            .containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple(newCandidate.getId(), "NEW"),
                org.assertj.core.groups.Tuple.tuple(newCompleted.getId(), "UNSUPPORTED_COMPLETED")
            );

        var candidates = lifecycleRepository.findAll(
            assetClass,
            exchange,
            "UNSUPPORTED_CANDIDATE",
            observedStart,
            observedEnd,
            PageRequest.of(0, 20)
        );
        var completed = lifecycleRepository.findAll(
            assetClass,
            exchange,
            "UNSUPPORTED_COMPLETED",
            observedStart,
            observedEnd,
            PageRequest.of(0, 20)
        );
        assertThat(candidates).isEmpty();
        assertThat(completed.getContent())
            .extracting(AdminMarketSymbolLifecycleRepository.LifecycleItem::symbolId)
            .containsExactly(newCompleted.getId());
    }

    @Test
    void lifecycleFilterIndexesAreUsableByPostgresExecutionPlans() {
        String suffix = suffix();
        String assetClass = "admin_plan_" + suffix;
        String exchange = "ADMIN_PLAN_" + suffix.toUpperCase();
        Instant observedStart = Instant.parse("2026-08-14T15:00:00Z");
        Instant observedEnd = Instant.parse("2026-08-15T15:00:00Z");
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
        String newPlan = explain(
            """
            select id
            from market_symbol
            where asset_class = ?
              and exchange = ?
              and first_seen_at >= ?
              and first_seen_at < ?
            """,
            assetClass,
            exchange,
            Timestamp.from(observedStart),
            Timestamp.from(observedEnd)
        );
        String activePlan = explain(
            """
            select id
            from market_symbol
            where asset_class = ?
              and exchange = ?
              and status <> 'DELISTED'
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
              and history.observed_at >= ?
              and history.observed_at < ?
            order by history.market_symbol_id, history.observed_at desc, history.id desc
            """,
            assetClass,
            exchange,
            Timestamp.from(observedStart),
            Timestamp.from(observedEnd)
        );

        assertThat(newPlan).contains("idx_market_symbol_admin_lifecycle_scope");
        assertThat(activePlan).contains("idx_market_symbol_admin_lifecycle_current");
        assertThat(completedPlan).contains("idx_market_symbol_status_history_admin_lifecycle");

        String actualNewPlan = explainLifecycleQuery(
            "NEW", assetClass, exchange, observedStart, observedEnd
        );
        String actualActivePlan = explainLifecycleQuery(
            "ACTIVE", assetClass, exchange, observedStart, observedEnd
        );
        String actualCompletedPlan = explainLifecycleQuery(
            "UNSUPPORTED_COMPLETED", assetClass, exchange, observedStart, observedEnd
        );
        assertThat(actualNewPlan).contains("idx_market_symbol_admin_lifecycle_scope");
        assertThat(actualActivePlan).contains("idx_market_symbol_admin_lifecycle_current");
        assertThat(actualCompletedPlan).contains("idx_market_symbol_status_history_admin_lifecycle");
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
        String exchange,
        Instant observedStart,
        Instant observedEnd
    ) {
        String sql = (String) ReflectionTestUtils.getField(
            AdminMarketSymbolLifecycleRepository.class,
            "FIND_ITEMS_SQL"
        );
        assertThat(sql).isNotNull();
        MapSqlParameterSource parameters = new MapSqlParameterSource()
            .addValue("assetClass", assetClass)
            .addValue("exchange", exchange)
            .addValue("observedStart", Timestamp.from(observedStart))
            .addValue("observedEnd", Timestamp.from(observedEnd))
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
