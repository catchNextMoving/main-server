package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunDetail;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleSummary;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecution;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTargetStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataTargetSelectionReason;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionTargetRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolLifecycleEventRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.market.symbol.infra.AdminMarketSymbolLifecycleRepository;

class AdminBatchQueryServiceTest {

    private final DailyMarketDataRunRepository runRepository = mock(DailyMarketDataRunRepository.class);
    private final DailyMarketDataSymbolRunRepository symbolRunRepository =
        mock(DailyMarketDataSymbolRunRepository.class);
    private final DailyMarketDataSymbolLifecycleEventRepository lifecycleEventRepository =
        mock(DailyMarketDataSymbolLifecycleEventRepository.class);
    private final DailyMarketDataExpectedFileRepository expectedFileRepository =
        mock(DailyMarketDataExpectedFileRepository.class);
    private final DailyMarketDataBatchExecutionRepository batchExecutionRepository =
        mock(DailyMarketDataBatchExecutionRepository.class);
    private final DailyMarketDataBatchExecutionTargetRepository batchExecutionTargetRepository =
        mock(DailyMarketDataBatchExecutionTargetRepository.class);
    private final AdminMarketSymbolLifecycleRepository lifecycleRepository =
        mock(AdminMarketSymbolLifecycleRepository.class);
    private final AdminBatchQueryService runQueryService = new AdminBatchQueryService(
        runRepository,
        symbolRunRepository,
        expectedFileRepository,
        batchExecutionTargetRepository,
        new AdminDailyRunResponseAssembler()
    );
    private final AdminBatchExecutionQueryService executionQueryService =
        new AdminBatchExecutionQueryService(
            batchExecutionRepository,
            batchExecutionTargetRepository,
            Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
        );
    private final AdminSymbolLifecycleQueryService lifecycleQueryService =
        new AdminSymbolLifecycleQueryService(
            lifecycleRepository,
            lifecycleEventRepository,
            Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
        );

    @Test
    void lifecycleSummaryUsesCurrentDisjointCounts() {
        when(lifecycleRepository.countCurrentByCategory("crypto", "BINANCE"))
            .thenReturn(new AdminMarketSymbolLifecycleRepository.LifecycleCounts(10, 3, 2, 1));

        SymbolLifecycleSummary result = lifecycleQueryService.lifecycleSummary("CRYPTO", "binance");

        assertThat(result.asOf()).isEqualTo(Instant.parse("2026-08-17T00:00:00Z"));
        assertThat(result.observationZone()).isEqualTo("Asia/Seoul");
        assertThat(result.activeSymbolCount()).isEqualTo(10);
        assertThat(result.notTradingSymbolCount()).isEqualTo(3);
        assertThat(result.unsupportedCandidateCount()).isEqualTo(2);
        assertThat(result.unsupportedCompletedCount()).isEqualTo(1);
    }

    @Test
    void activeLifecycleUsesCurrentHealthySymbols() {
        PageRequest request = PageRequest.of(0, 50);
        var activeItem = lifecycleItem("ACTIVE");
        when(lifecycleRepository.findCurrent(
            "crypto",
            "BINANCE",
            "ACTIVE",
            request
        )).thenReturn(new PageImpl<>(List.of(activeItem), request, 1));

        var result = lifecycleQueryService.lifecycle(
            "crypto",
            "BINANCE",
            AdminSymbolLifecycleCategory.ACTIVE,
            1,
            50
        );

        assertThat(result.category()).isEqualTo("ACTIVE");
        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.symbol()).isEqualTo("ETHUSDT");
            assertThat(item.lifecycleCategory()).isEqualTo("ACTIVE");
            assertThat(item.reasonCode()).isEqualTo("ACTIVE");
        });
        verify(lifecycleRepository).findCurrent(
            "crypto",
            "BINANCE",
            "ACTIVE",
            request
        );
    }

    @Test
    void notTradingLifecycleUsesSeparateCategoryAndReason() {
        PageRequest request = PageRequest.of(0, 50);
        var notTradingItem = lifecycleItem("NOT_TRADING");
        when(lifecycleRepository.findCurrent(
            "crypto",
            "BINANCE",
            "NOT_TRADING",
            request
        )).thenReturn(new PageImpl<>(List.of(notTradingItem), request, 1));

        var result = lifecycleQueryService.lifecycle(
            "crypto",
            "BINANCE",
            AdminSymbolLifecycleCategory.NOT_TRADING,
            1,
            50
        );

        assertThat(result.category()).isEqualTo("NOT_TRADING");
        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.lifecycleCategory()).isEqualTo("NOT_TRADING");
            assertThat(item.reasonCode()).isEqualTo("PROVIDER_NOT_TRADING");
        });
    }

    @Test
    void allLifecycleReturnsConcreteCategoryOnEveryItem() {
        PageRequest request = PageRequest.of(0, 50);
        var activeItem = lifecycleItem("ACTIVE");
        when(lifecycleRepository.findCurrent(
            "crypto", "BINANCE", "ALL", request
        )).thenReturn(new PageImpl<>(List.of(activeItem), request, 1));

        var result = lifecycleQueryService.lifecycle(
            "crypto",
            "BINANCE",
            AdminSymbolLifecycleCategory.ALL,
            1,
            50
        );

        assertThat(result.category()).isEqualTo("ALL");
        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.symbol()).isEqualTo("ETHUSDT");
            assertThat(item.lifecycleCategory()).isEqualTo("ACTIVE");
            assertThat(item.reasonCode()).isEqualTo("ACTIVE");
        });
        verify(lifecycleRepository).findCurrent(
            "crypto", "BINANCE", "ALL", request
        );
    }

    @Test
    void symbolDetailSeparatesSourcePipelineAndFileAttemptStacks() {
        DailyMarketDataRun run = new DailyMarketDataRun(
            LocalDate.of(2026, 8, 14),
            "SPOT,USD_M_FUTURES:USDT:5m,1h,1d",
            6,
            18,
            3,
            3
        );
        ReflectionTestUtils.setField(run, "id", 10L);
        MarketSymbol symbol = new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        );
        ReflectionTestUtils.setField(symbol, "id", 20L);
        DailyMarketDataSymbolRun symbolRun = new DailyMarketDataSymbolRun(run, symbol, 3);
        ReflectionTestUtils.setField(symbolRun, "id", 30L);
        ReflectionTestUtils.setField(symbolRun, "sourceCheckAttemptCount", 7);
        ReflectionTestUtils.setField(symbolRun, "pipelineAttemptCount", 4);
        ReflectionTestUtils.setField(symbolRun, "status", DailyMarketDataRunStatus.RETRY_EXHAUSTED);
        ReflectionTestUtils.setField(symbolRun, "failureStage", "INGESTING");
        ReflectionTestUtils.setField(symbolRun, "consecutivePipelineFailureCount", 3);
        ReflectionTestUtils.setField(symbolRun, "checkErrorFileCount", 1);
        Instant retryExhaustedAt = Instant.parse("2026-08-15T04:00:00Z");
        ReflectionTestUtils.setField(symbolRun, "retryExhaustedAt", retryExhaustedAt);
        ReflectionTestUtils.setField(symbolRun, "errorMessage", "checksum mismatch");

        DailyMarketDataExpectedFile expectedFile = new DailyMarketDataExpectedFile(
            symbolRun,
            "5m",
            "https://data.binance.test/BTCUSDT-5m.zip"
        );
        ReflectionTestUtils.setField(expectedFile, "id", 40L);
        expectedFile.recordCheckError(
            "IllegalStateException: temporary network failure",
            Instant.parse("2026-08-15T01:00:00Z")
        );
        MarketDataFile dataFile = new MarketDataFile(
            symbol,
            MarketDataType.KLINES,
            "5m",
            MarketDataPeriodType.DAILY,
            LocalDate.of(2026, 8, 14),
            expectedFile.getSourceUrl()
        );
        ReflectionTestUtils.setField(dataFile, "id", 50L);
        Instant claimedAt = Instant.parse("2026-08-15T01:01:00Z");
        dataFile.markClaimed(claimedAt, claimedAt.plus(Duration.ofMinutes(60)));
        dataFile.markFailed("checksum mismatch", claimedAt.plus(Duration.ofMinutes(30)));
        expectedFile.linkMarketDataFile(dataFile);
        when(symbolRunRepository.findById(30L)).thenReturn(Optional.of(symbolRun));
        when(expectedFileRepository.findAllBySymbolRunIdOrderByIdAsc(30L)).thenReturn(List.of(expectedFile));

        DailySymbolRunDetail result = runQueryService.symbolRun(30L);

        assertThat(result.symbolRun().sourceCheckAttemptCount()).isEqualTo(7);
        assertThat(result.symbolRun().pipelineAttemptCount()).isEqualTo(4);
        assertThat(result.symbolRun().consecutivePipelineFailureCount()).isEqualTo(3);
        assertThat(result.symbolRun().pipelineFailureLimit()).isEqualTo(3);
        assertThat(result.symbolRun().checkErrorFileCount()).isEqualTo(1);
        assertThat(result.symbolRun().failureStage()).isEqualTo("INGESTING");
        assertThat(result.symbolRun().retryExhaustedAt()).isEqualTo(retryExhaustedAt);
        assertThat(result.expectedFiles()).singleElement().satisfies(file -> {
            assertThat(file.status()).isEqualTo("CHECK_ERROR");
            assertThat(file.checkErrorMessage()).isEqualTo(
                "IllegalStateException: temporary network failure"
            );
            assertThat(file.dataFile().attemptCount()).isEqualTo(1);
            assertThat(file.dataFile().errorMessage()).isEqualTo("checksum mismatch");
        });
    }

    @Test
    void runListKeepsRequestedOneBasedPagination() {
        DailyMarketDataRun run = new DailyMarketDataRun(
            LocalDate.of(2026, 8, 14), "scope", 6, 18, 3, 3
        );
        ReflectionTestUtils.setField(run, "id", 1L);
        PageRequest request = PageRequest.of(1, 10);
        when(runRepository.findAllByOrderByTargetDayDescIdDesc(request))
            .thenReturn(new PageImpl<>(List.of(run), request, 11));

        var result = runQueryService.runs(null, null, 2, 10);

        assertThat(result.pagination().page()).isEqualTo(2);
        assertThat(result.pagination().totalElements()).isEqualTo(11);
        assertThat(result.items()).singleElement().satisfies(item ->
            assertThat(item.id()).isEqualTo(1L)
        );
        verify(runRepository).findAllByOrderByTargetDayDescIdDesc(eq(request));
    }

    @Test
    void runListProjectsLatestExecutionTargetDurationWithOneBatchQuery() {
        DailyMarketDataRun run = new DailyMarketDataRun(
            LocalDate.of(2026, 8, 14), "scope", 3, 6, 3, 3
        );
        ReflectionTestUtils.setField(run, "id", 1L);
        PageRequest request = PageRequest.of(0, 20);
        DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration duration =
            mock(DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration.class);
        when(duration.getRunId()).thenReturn(1L);
        when(duration.getDurationMs()).thenReturn(705_000L);
        when(runRepository.findAllByOrderByTargetDayDescIdDesc(request))
            .thenReturn(new PageImpl<>(List.of(run), request, 1));
        when(batchExecutionTargetRepository.findLatestRunTargetDurations(List.of(1L)))
            .thenReturn(List.of(duration));

        var result = runQueryService.runs(null, null, 1, 20);

        assertThat(result.items()).singleElement().satisfies(item ->
            assertThat(item.targetDurationMs()).isEqualTo(705_000L)
        );
        verify(batchExecutionTargetRepository).findLatestRunTargetDurations(List.of(1L));
    }

    @Test
    void runDetailProjectsLatestExecutionTargetDuration() {
        DailyMarketDataRun run = new DailyMarketDataRun(
            LocalDate.of(2026, 8, 14), "scope", 3, 6, 3, 3
        );
        ReflectionTestUtils.setField(run, "id", 1L);
        DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration duration =
            mock(DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration.class);
        when(duration.getRunId()).thenReturn(1L);
        when(duration.getDurationMs()).thenReturn(705_000L);
        when(runRepository.findById(1L)).thenReturn(Optional.of(run));
        when(batchExecutionTargetRepository.findLatestRunTargetDurations(List.of(1L)))
            .thenReturn(List.of(duration));

        var result = runQueryService.run(1L);

        assertThat(result.run().targetDurationMs()).isEqualTo(705_000L);
    }

    @Test
    void runListFiltersByTargetDay() {
        LocalDate targetDay = LocalDate.of(2026, 8, 15);
        PageRequest request = PageRequest.of(0, 20);
        when(runRepository.findAllByTargetDayOrderByTargetDayDescIdDesc(targetDay, request))
            .thenReturn(new PageImpl<>(List.of(), request, 0));

        runQueryService.runs(targetDay, null, 1, 20);

        verify(runRepository).findAllByTargetDayOrderByTargetDayDescIdDesc(targetDay, request);
    }

    @Test
    void runListCombinesTargetDayAndStatusFilters() {
        LocalDate targetDay = LocalDate.of(2026, 8, 15);
        PageRequest request = PageRequest.of(0, 20);
        when(runRepository.findAllByTargetDayAndStatusOrderByTargetDayDescIdDesc(
            targetDay,
            DailyMarketDataRunStatus.RETRY_EXHAUSTED,
            request
        )).thenReturn(new PageImpl<>(List.of(), request, 0));

        runQueryService.runs(targetDay, DailyMarketDataRunStatus.RETRY_EXHAUSTED, 1, 20);

        verify(runRepository).findAllByTargetDayAndStatusOrderByTargetDayDescIdDesc(
            targetDay,
            DailyMarketDataRunStatus.RETRY_EXHAUSTED,
            request
        );
    }

    @Test
    void currentExecutionReturnsExplicitNullWhenThereIsNoActiveExecution() {
        when(batchExecutionRepository.findFirstByStatusInAndVisibleUntilAfterOrderByStartedAtDescIdDesc(
            eq(List.of(
                DailyMarketDataBatchExecutionStatus.STARTING,
                DailyMarketDataBatchExecutionStatus.STARTED,
                DailyMarketDataBatchExecutionStatus.STOPPING
            )),
            eq(Instant.parse("2026-08-17T00:00:00Z"))
        )).thenReturn(Optional.empty());

        assertThat(executionQueryService.currentExecution().execution()).isNull();
    }

    @Test
    void executionHistoryFiltersStartedAtBySeoulDayAndUsesTargetSnapshot() {
        LocalDate executedOn = LocalDate.of(2026, 8, 15);
        Instant executionStartedAt = Instant.parse("2026-08-14T16:00:00Z");
        DailyMarketDataBatchExecution execution = new DailyMarketDataBatchExecution(
            101L, "BINANCE:ALL", executionStartedAt
        );
        ReflectionTestUtils.setField(execution, "id", 11L);
        execution.planTargets(1, executionStartedAt.plusSeconds(1));
        DailyMarketDataRun run = new DailyMarketDataRun(
            LocalDate.of(2026, 8, 13), "BINANCE:ALL", 3, 6, 3, 3
        );
        ReflectionTestUtils.setField(run, "id", 20L);
        DailyMarketDataBatchExecutionTarget target = new DailyMarketDataBatchExecutionTarget(
            execution,
            run.getTargetDay(),
            run,
            DailyMarketDataTargetSelectionReason.BACKLOG
        );
        target.start(Instant.parse("2026-08-14T16:01:00Z"));
        target.complete(
            run,
            DailyMarketDataBatchExecutionTargetStatus.COMPLETED,
            Instant.parse("2026-08-14T16:11:15Z")
        );
        PageRequest request = PageRequest.of(0, 20);
        when(batchExecutionRepository
            .findAllByStartedAtGreaterThanEqualAndStartedAtLessThanOrderByStartedAtDescIdDesc(
                Instant.parse("2026-08-14T15:00:00Z"),
                Instant.parse("2026-08-15T15:00:00Z"),
                request
            )).thenReturn(new PageImpl<>(List.of(execution), request, 1));
        when(batchExecutionTargetRepository.findAllByBatchExecutionIdInOrderByTargetDayAsc(List.of(11L)))
            .thenReturn(List.of(target));

        var result = executionQueryService.executions(executedOn, 1, 20);

        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.batchExecutionId()).isEqualTo(101L);
            assertThat(item.plannedTargetCount()).isEqualTo(1);
            assertThat(item.targets()).singleElement().satisfies(targetItem -> {
                assertThat(targetItem.runId()).isEqualTo(20L);
                assertThat(targetItem.selectionReason()).isEqualTo("BACKLOG");
                assertThat(targetItem.durationMs()).isEqualTo(615_000L);
            });
        });
    }

    @Test
    void unfinishedSymbolGroupIsAppliedBeforePagination() {
        DailyMarketDataRun run = new DailyMarketDataRun(
            LocalDate.of(2026, 8, 16), "scope", 3, 6, 3, 3
        );
        ReflectionTestUtils.setField(run, "id", 10L);
        PageRequest request = PageRequest.of(1, 5);
        when(runRepository.findById(10L)).thenReturn(Optional.of(run));
        when(symbolRunRepository.searchAdminRuns(10L, null, "UNFINISHED", null, "", request))
            .thenReturn(new PageImpl<>(List.of(), request, 17));

        var result = runQueryService.symbolRuns(
            10L, null, AdminSymbolRunStatusGroup.UNFINISHED, null, null, 2, 5
        );

        assertThat(result.pagination().page()).isEqualTo(2);
        assertThat(result.pagination().totalElements()).isEqualTo(17);
        verify(symbolRunRepository).searchAdminRuns(10L, null, "UNFINISHED", null, "", request);
    }

    @Test
    void lifecycleEventSummaryCountsStoredTargetDayEvents() {
        LocalDate targetDay = LocalDate.of(2026, 8, 16);
        DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount newCount =
            mock(DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount.class);
        DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount completedCount =
            mock(DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount.class);
        when(newCount.getEventType()).thenReturn(DailyMarketDataSymbolLifecycleEventType.NEW);
        when(newCount.getCount()).thenReturn(2L);
        when(completedCount.getEventType())
            .thenReturn(DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED);
        when(completedCount.getCount()).thenReturn(1L);
        when(lifecycleEventRepository.countByTargetDay(targetDay))
            .thenReturn(List.of(newCount, completedCount));

        var result = lifecycleQueryService.lifecycleEventSummary(targetDay);

        assertThat(result.targetDay()).isEqualTo(targetDay);
        assertThat(result.newSymbolCount()).isEqualTo(2);
        assertThat(result.unsupportedCompletedCount()).isEqualTo(1);
    }

    @Test
    void lifecycleEventSummaryCountsAllTargetDaysWhenTargetDayIsMissing() {
        DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount newCount =
            mock(DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount.class);
        DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount completedCount =
            mock(DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount.class);
        when(newCount.getEventType()).thenReturn(DailyMarketDataSymbolLifecycleEventType.NEW);
        when(newCount.getCount()).thenReturn(5L);
        when(completedCount.getEventType())
            .thenReturn(DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED);
        when(completedCount.getCount()).thenReturn(2L);
        when(lifecycleEventRepository.countAllByEventType())
            .thenReturn(List.of(newCount, completedCount));

        var result = lifecycleQueryService.lifecycleEventSummary(null);

        assertThat(result.targetDay()).isNull();
        assertThat(result.newSymbolCount()).isEqualTo(5);
        assertThat(result.unsupportedCompletedCount()).isEqualTo(2);
        verify(lifecycleEventRepository).countAllByEventType();
    }

    @Test
    void lifecycleEventListReturnsStoredRunAndTargetDay() {
        LocalDate targetDay = LocalDate.of(2026, 8, 16);
        DailyMarketDataRun run = new DailyMarketDataRun(targetDay, "scope", 3, 6, 3, 3);
        ReflectionTestUtils.setField(run, "id", 10L);
        MarketSymbol symbol = new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        );
        ReflectionTestUtils.setField(symbol, "id", 100L);
        DailyMarketDataSymbolLifecycleEvent event = new DailyMarketDataSymbolLifecycleEvent(
            DailyMarketDataSymbolLifecycleEventType.NEW,
            run,
            symbol,
            Instant.parse("2026-08-17T00:30:00Z"),
            null
        );
        ReflectionTestUtils.setField(event, "id", 1L);
        PageRequest request = PageRequest.of(0, 20);
        when(lifecycleEventRepository.findAdminEvents(targetDay, null, request))
            .thenReturn(new PageImpl<>(List.of(event), request, 1));

        var result = lifecycleQueryService.lifecycleEvents(
            targetDay, AdminSymbolLifecycleEventType.ALL, 1, 20
        );

        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.eventId()).isEqualTo(1L);
            assertThat(item.targetDay()).isEqualTo(targetDay);
            assertThat(item.runId()).isEqualTo(10L);
            assertThat(item.symbolId()).isEqualTo(100L);
            assertThat(item.eventType()).isEqualTo("NEW");
        });
    }

    @Test
    void lifecycleEventListQueriesAllTargetDaysInLatestOrderWhenTargetDayIsMissing() {
        LocalDate storedTargetDay = LocalDate.of(2026, 8, 16);
        DailyMarketDataRun run = new DailyMarketDataRun(storedTargetDay, "scope", 3, 6, 3, 3);
        ReflectionTestUtils.setField(run, "id", 10L);
        MarketSymbol symbol = new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        );
        ReflectionTestUtils.setField(symbol, "id", 100L);
        DailyMarketDataSymbolLifecycleEvent event = new DailyMarketDataSymbolLifecycleEvent(
            DailyMarketDataSymbolLifecycleEventType.NEW,
            run,
            symbol,
            Instant.parse("2026-08-17T00:30:00Z"),
            null
        );
        ReflectionTestUtils.setField(event, "id", 1L);
        PageRequest request = PageRequest.of(0, 20);
        when(lifecycleEventRepository.findAllAdminEvents(null, request))
            .thenReturn(new PageImpl<>(List.of(event), request, 1));

        var result = lifecycleQueryService.lifecycleEvents(
            null, AdminSymbolLifecycleEventType.ALL, 1, 20
        );

        assertThat(result.targetDay()).isNull();
        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.targetDay()).isEqualTo(storedTargetDay);
            assertThat(item.runId()).isEqualTo(10L);
        });
        verify(lifecycleEventRepository).findAllAdminEvents(null, request);
    }

    private AdminMarketSymbolLifecycleRepository.LifecycleItem lifecycleItem(String category) {
        return new AdminMarketSymbolLifecycleRepository.LifecycleItem(
            21L,
            category,
            "BINANCE",
            "SPOT",
            "ETHUSDT",
            "ETH/USDT",
            "TRADING",
            "TRADING",
            0,
            null,
            Instant.parse("2026-08-01T00:00:00Z"),
            Instant.parse("2026-08-15T00:00:00Z"),
            null
        );
    }
}
