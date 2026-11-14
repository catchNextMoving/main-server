package wcwdfu.weasel.admin.batch.service

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Optional
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecution
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTargetStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataTargetSelectionReason
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionTargetRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolLifecycleEventRepository

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.PageRequest
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.*
import wcwdfu.weasel.market.collection.domain.*
import wcwdfu.weasel.market.collection.infra.*
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.datafile.domain.MarketDataType
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import wcwdfu.weasel.market.symbol.infra.AdminMarketSymbolLifecycleRepository
import java.time.*
import java.util.*

class AdminBatchQueryServiceTest {
    private val runRepository: DailyMarketDataRunRepository = Mockito.mock<DailyMarketDataRunRepository>(
        DailyMarketDataRunRepository::class.java
    )
    private val symbolRunRepository: DailyMarketDataSymbolRunRepository =
        Mockito.mock<DailyMarketDataSymbolRunRepository>(
            DailyMarketDataSymbolRunRepository::class.java
        )
    private val lifecycleEventRepository: DailyMarketDataSymbolLifecycleEventRepository =
        Mockito.mock<DailyMarketDataSymbolLifecycleEventRepository>(
            DailyMarketDataSymbolLifecycleEventRepository::class.java
        )
    private val expectedFileRepository: DailyMarketDataExpectedFileRepository =
        Mockito.mock<DailyMarketDataExpectedFileRepository>(
            DailyMarketDataExpectedFileRepository::class.java
        )
    private val batchExecutionRepository: DailyMarketDataBatchExecutionRepository =
        Mockito.mock<DailyMarketDataBatchExecutionRepository>(
            DailyMarketDataBatchExecutionRepository::class.java
        )
    private val batchExecutionTargetRepository: DailyMarketDataBatchExecutionTargetRepository =
        Mockito.mock<DailyMarketDataBatchExecutionTargetRepository>(
            DailyMarketDataBatchExecutionTargetRepository::class.java
        )
    private val lifecycleRepository: AdminMarketSymbolLifecycleRepository =
        Mockito.mock<AdminMarketSymbolLifecycleRepository>(
            AdminMarketSymbolLifecycleRepository::class.java
        )
    private val runQueryService = AdminBatchQueryService(
        runRepository,
        symbolRunRepository,
        expectedFileRepository,
        batchExecutionTargetRepository,
        AdminDailyRunResponseAssembler()
    )
    private val executionQueryService = AdminBatchExecutionQueryService(
        batchExecutionRepository,
        batchExecutionTargetRepository,
        Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
    )
    private val lifecycleQueryService = AdminSymbolLifecycleQueryService(
        lifecycleRepository,
        lifecycleEventRepository,
        Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
    )

    @Test
    fun lifecycleSummaryUsesCurrentDisjointCounts() {
        org.mockito.kotlin.whenever(
            lifecycleRepository.countCurrentByCategory(
                "crypto",
                "BINANCE"
            )
        )
            .thenReturn(AdminMarketSymbolLifecycleRepository.LifecycleCounts(10, 3, 2, 1))

        val result = lifecycleQueryService.lifecycleSummary("CRYPTO", "binance")

        Assertions.assertThat(result.asOf).isEqualTo(Instant.parse("2026-08-17T00:00:00Z"))
        Assertions.assertThat(result.observationZone).isEqualTo("Asia/Seoul")
        Assertions.assertThat(result.activeSymbolCount).isEqualTo(10)
        Assertions.assertThat(result.notTradingSymbolCount).isEqualTo(3)
        Assertions.assertThat(result.unsupportedCandidateCount).isEqualTo(2)
        Assertions.assertThat(result.unsupportedCompletedCount).isEqualTo(1)
    }

    @Test
    fun activeLifecycleUsesCurrentHealthySymbols() {
        val request = PageRequest.of(0, 50)
        val activeItem = lifecycleItem("ACTIVE")
        org.mockito.kotlin.whenever(
            lifecycleRepository.findCurrent(
                "crypto",
                "BINANCE",
                "ACTIVE",
                request
            )
        ).thenReturn(
            PageImpl<AdminMarketSymbolLifecycleRepository.LifecycleItem>(
                java.util.List.of<AdminMarketSymbolLifecycleRepository.LifecycleItem>(activeItem), request, 1
            )
        )

        val result = lifecycleQueryService.lifecycle(
            "crypto",
            "BINANCE",
            AdminSymbolLifecycleCategory.ACTIVE,
            1,
            50
        )

        Assertions.assertThat(result.category).isEqualTo("ACTIVE")
        Assertions.assertThat<SymbolLifecycleItem?>(result.items).singleElement()
            .satisfies(ThrowingConsumer { item: SymbolLifecycleItem ->
                Assertions.assertThat(item.symbol).isEqualTo("ETHUSDT")
                Assertions.assertThat(item.lifecycleCategory).isEqualTo("ACTIVE")
                Assertions.assertThat(item.reasonCode).isEqualTo("ACTIVE")
            })
        Mockito.verify<AdminMarketSymbolLifecycleRepository>(lifecycleRepository).findCurrent(
            "crypto",
            "BINANCE",
            "ACTIVE",
            request
        )
    }

    @Test
    fun notTradingLifecycleUsesSeparateCategoryAndReason() {
        val request = PageRequest.of(0, 50)
        val notTradingItem = lifecycleItem("NOT_TRADING")
        org.mockito.kotlin.whenever(
            lifecycleRepository.findCurrent(
                "crypto",
                "BINANCE",
                "NOT_TRADING",
                request
            )
        ).thenReturn(
            PageImpl<AdminMarketSymbolLifecycleRepository.LifecycleItem>(
                java.util.List.of<AdminMarketSymbolLifecycleRepository.LifecycleItem>(notTradingItem), request, 1
            )
        )

        val result = lifecycleQueryService.lifecycle(
            "crypto",
            "BINANCE",
            AdminSymbolLifecycleCategory.NOT_TRADING,
            1,
            50
        )

        Assertions.assertThat(result.category).isEqualTo("NOT_TRADING")
        Assertions.assertThat<SymbolLifecycleItem?>(result.items).singleElement()
            .satisfies(ThrowingConsumer { item: SymbolLifecycleItem ->
                Assertions.assertThat(item.lifecycleCategory).isEqualTo("NOT_TRADING")
                Assertions.assertThat(item.reasonCode).isEqualTo("PROVIDER_NOT_TRADING")
            })
    }

    @Test
    fun allLifecycleReturnsConcreteCategoryOnEveryItem() {
        val request = PageRequest.of(0, 50)
        val activeItem = lifecycleItem("ACTIVE")
        org.mockito.kotlin.whenever(
            lifecycleRepository.findCurrent(
                "crypto", "BINANCE", "ALL", request
            )
        ).thenReturn(
            PageImpl<AdminMarketSymbolLifecycleRepository.LifecycleItem>(
                java.util.List.of<AdminMarketSymbolLifecycleRepository.LifecycleItem>(activeItem), request, 1
            )
        )

        val result = lifecycleQueryService.lifecycle(
            "crypto",
            "BINANCE",
            AdminSymbolLifecycleCategory.ALL,
            1,
            50
        )

        Assertions.assertThat(result.category).isEqualTo("ALL")
        Assertions.assertThat<SymbolLifecycleItem?>(result.items).singleElement()
            .satisfies(ThrowingConsumer { item: SymbolLifecycleItem ->
                Assertions.assertThat(item.symbol).isEqualTo("ETHUSDT")
                Assertions.assertThat(item.lifecycleCategory).isEqualTo("ACTIVE")
                Assertions.assertThat(item.reasonCode).isEqualTo("ACTIVE")
            })
        Mockito.verify<AdminMarketSymbolLifecycleRepository>(lifecycleRepository).findCurrent(
            "crypto", "BINANCE", "ALL", request
        )
    }

    @Test
    fun symbolDetailSeparatesSourcePipelineAndFileAttemptStacks() {
        val run = DailyMarketDataRun(
            LocalDate.of(2026, 8, 14),
            "SPOT,USD_M_FUTURES:USDT:5m,1h,1d",
            6,
            18,
            3,
            3
        )
        ReflectionTestUtils.setField(run, "id", 10L)
        val symbol = MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        )
        ReflectionTestUtils.setField(symbol, "id", 20L)
        val symbolRun = DailyMarketDataSymbolRun(run, symbol, 3)
        ReflectionTestUtils.setField(symbolRun, "id", 30L)
        ReflectionTestUtils.setField(symbolRun, "sourceCheckAttemptCount", 7)
        ReflectionTestUtils.setField(symbolRun, "pipelineAttemptCount", 4)
        ReflectionTestUtils.setField(symbolRun, "status", DailyMarketDataRunStatus.RETRY_EXHAUSTED)
        ReflectionTestUtils.setField(symbolRun, "failureStage", "INGESTING")
        ReflectionTestUtils.setField(symbolRun, "consecutivePipelineFailureCount", 3)
        ReflectionTestUtils.setField(symbolRun, "checkErrorFileCount", 1)
        val retryExhaustedAt = Instant.parse("2026-08-15T04:00:00Z")
        ReflectionTestUtils.setField(symbolRun, "retryExhaustedAt", retryExhaustedAt)
        ReflectionTestUtils.setField(symbolRun, "errorMessage", "checksum mismatch")

        val expectedFile = DailyMarketDataExpectedFile(
            symbolRun,
            "5m",
            "https://data.binance.test/BTCUSDT-5m.zip"
        )
        ReflectionTestUtils.setField(expectedFile, "id", 40L)
        expectedFile.recordCheckError(
            "IllegalStateException: temporary network failure",
            Instant.parse("2026-08-15T01:00:00Z")
        )
        val dataFile = MarketDataFile(
            symbol,
            MarketDataType.KLINES,
            "5m",
            MarketDataPeriodType.DAILY,
            LocalDate.of(2026, 8, 14),
            expectedFile.sourceUrl
        )
        ReflectionTestUtils.setField(dataFile, "id", 50L)
        val claimedAt = Instant.parse("2026-08-15T01:01:00Z")
        dataFile.markClaimed(claimedAt, claimedAt.plus(Duration.ofMinutes(60)))
        dataFile.markFailed("checksum mismatch", claimedAt.plus(Duration.ofMinutes(30)))
        expectedFile.linkMarketDataFile(dataFile)
        org.mockito.kotlin.whenever(symbolRunRepository.findById(30L))
            .thenReturn(Optional.of<DailyMarketDataSymbolRun>(symbolRun))
        org.mockito.kotlin.whenever(
            expectedFileRepository.findAllBySymbolRunIdOrderByIdAsc(
                30L
            )
        ).thenReturn(
            java.util.List.of<DailyMarketDataExpectedFile>(expectedFile)
        )

        val result = runQueryService.symbolRun(30L)

        Assertions.assertThat(result.symbolRun!!.sourceCheckAttemptCount).isEqualTo(7)
        Assertions.assertThat(result.symbolRun.pipelineAttemptCount).isEqualTo(4)
        Assertions.assertThat(result.symbolRun.consecutivePipelineFailureCount).isEqualTo(3)
        Assertions.assertThat(result.symbolRun.pipelineFailureLimit).isEqualTo(3)
        Assertions.assertThat(result.symbolRun.checkErrorFileCount).isEqualTo(1)
        Assertions.assertThat(result.symbolRun.failureStage).isEqualTo("INGESTING")
        Assertions.assertThat(result.symbolRun.retryExhaustedAt).isEqualTo(retryExhaustedAt)
        Assertions.assertThat<ExpectedFile?>(result.expectedFiles).singleElement()
            .satisfies(ThrowingConsumer { file: ExpectedFile ->
                Assertions.assertThat(file.status).isEqualTo("CHECK_ERROR")
                Assertions.assertThat(file.checkErrorMessage).isEqualTo(
                    "IllegalStateException: temporary network failure"
                )
                Assertions.assertThat(file.dataFile!!.attemptCount).isEqualTo(1)
                Assertions.assertThat(file.dataFile.errorMessage).isEqualTo("checksum mismatch")
            })
    }

    @Test
    fun runListKeepsRequestedOneBasedPagination() {
        val run = DailyMarketDataRun(
            LocalDate.of(2026, 8, 14), "scope", 6, 18, 3, 3
        )
        ReflectionTestUtils.setField(run, "id", 1L)
        val request = PageRequest.of(1, 10)
        org.mockito.kotlin.whenever(runRepository.findAllByOrderByTargetDayDescIdDesc(request))
            .thenReturn(PageImpl<DailyMarketDataRun>(java.util.List.of<DailyMarketDataRun>(run), request, 11))

        val result = runQueryService.runs(null, null, 2, 10)

        Assertions.assertThat(result.pagination!!.page).isEqualTo(2)
        Assertions.assertThat(result.pagination.totalElements).isEqualTo(11)
        Assertions.assertThat<DailyRunSummary?>(result.items).singleElement()
            .satisfies(ThrowingConsumer { item: DailyRunSummary -> Assertions.assertThat(item.id).isEqualTo(1L) }
            )
        Mockito.verify<DailyMarketDataRunRepository>(runRepository)
            .findAllByOrderByTargetDayDescIdDesc(org.mockito.kotlin.eq(request))
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.NullSource
    @org.junit.jupiter.params.provider.ValueSource(longs = [705000L])
    fun runListProjectsLatestExecutionTargetDurationWithOneBatchQuery(expectedDurationMs: Long?) {
        val run = DailyMarketDataRun(
            LocalDate.of(2026, 8, 14), "scope", 3, 6, 3, 3
        )
        ReflectionTestUtils.setField(run, "id", 1L)
        val request = PageRequest.of(0, 20)
        val duration: DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration =
            Mockito.mock<DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration>(
                DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration::class.java
            )
        org.mockito.kotlin.whenever(duration.runId).thenReturn(1L)
        org.mockito.kotlin.whenever(duration.durationMs).thenReturn(expectedDurationMs)
        org.mockito.kotlin.whenever(runRepository.findAllByOrderByTargetDayDescIdDesc(request))
            .thenReturn(PageImpl<DailyMarketDataRun>(java.util.List.of<DailyMarketDataRun>(run), request, 1))
        org.mockito.kotlin.whenever(
            batchExecutionTargetRepository.findLatestRunTargetDurations(mutableListOf<Long>(1L))
        )
            .thenReturn(java.util.List.of<DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration>(duration))

        val result = runQueryService.runs(null, null, 1, 20)

        Assertions.assertThat<DailyRunSummary?>(result.items).singleElement()
            .satisfies(ThrowingConsumer { item: DailyRunSummary ->
                Assertions.assertThat(item.targetDurationMs).isEqualTo(expectedDurationMs)
            }
            )
        Mockito.verify<DailyMarketDataBatchExecutionTargetRepository>(batchExecutionTargetRepository)
            .findLatestRunTargetDurations(mutableListOf<Long>(1L))
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.NullSource
    @org.junit.jupiter.params.provider.ValueSource(longs = [705000L])
    fun runDetailProjectsLatestExecutionTargetDuration(expectedDurationMs: Long?) {
        val run = DailyMarketDataRun(
            LocalDate.of(2026, 8, 14), "scope", 3, 6, 3, 3
        )
        ReflectionTestUtils.setField(run, "id", 1L)
        val duration: DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration =
            Mockito.mock<DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration>(
                DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration::class.java
            )
        org.mockito.kotlin.whenever(duration.runId).thenReturn(1L)
        org.mockito.kotlin.whenever(duration.durationMs).thenReturn(expectedDurationMs)
        org.mockito.kotlin.whenever(runRepository.findById(1L))
            .thenReturn(Optional.of<DailyMarketDataRun>(run))
        org.mockito.kotlin.whenever(
            batchExecutionTargetRepository.findLatestRunTargetDurations(mutableListOf<Long>(1L))
        )
            .thenReturn(java.util.List.of<DailyMarketDataBatchExecutionTargetRepository.LatestRunTargetDuration>(duration))

        val result = runQueryService.run(1L)

        Assertions.assertThat(result.run!!.targetDurationMs).isEqualTo(expectedDurationMs)
    }

    @Test
    fun runListFiltersByTargetDay() {
        val targetDay = LocalDate.of(2026, 8, 15)
        val request = PageRequest.of(0, 20)
        org.mockito.kotlin.whenever(
            runRepository.findAllByTargetDayOrderByTargetDayDescIdDesc(
                targetDay,
                request
            )
        )
            .thenReturn(PageImpl<DailyMarketDataRun>(mutableListOf<DailyMarketDataRun>(), request, 0))

        runQueryService.runs(targetDay, null, 1, 20)

        Mockito.verify<DailyMarketDataRunRepository>(runRepository)
            .findAllByTargetDayOrderByTargetDayDescIdDesc(targetDay, request)
    }

    @Test
    fun runListCombinesTargetDayAndStatusFilters() {
        val targetDay = LocalDate.of(2026, 8, 15)
        val request = PageRequest.of(0, 20)
        org.mockito.kotlin.whenever(
            runRepository.findAllByTargetDayAndStatusOrderByTargetDayDescIdDesc(
                targetDay,
                DailyMarketDataRunStatus.RETRY_EXHAUSTED,
                request
            )
        ).thenReturn(PageImpl<DailyMarketDataRun>(mutableListOf<DailyMarketDataRun>(), request, 0))

        runQueryService.runs(targetDay, DailyMarketDataRunStatus.RETRY_EXHAUSTED, 1, 20)

        Mockito.verify<DailyMarketDataRunRepository>(runRepository)
            .findAllByTargetDayAndStatusOrderByTargetDayDescIdDesc(
                targetDay,
                DailyMarketDataRunStatus.RETRY_EXHAUSTED,
                request
            )
    }

    @Test
    fun currentExecutionReturnsExplicitNullWhenThereIsNoActiveExecution() {
        org.mockito.kotlin.whenever(
            batchExecutionRepository.findFirstByStatusInAndVisibleUntilAfterOrderByStartedAtDescIdDesc(
                org.mockito.kotlin.eq(
                    java.util.List.of<DailyMarketDataBatchExecutionStatus>(
                        DailyMarketDataBatchExecutionStatus.STARTING,
                        DailyMarketDataBatchExecutionStatus.STARTED,
                        DailyMarketDataBatchExecutionStatus.STOPPING
                    )
                ),
                org.mockito.kotlin.eq(Instant.parse("2026-08-17T00:00:00Z"))
            )
        ).thenReturn(Optional.empty<DailyMarketDataBatchExecution>())

        Assertions.assertThat<BatchExecutionSummary?>(executionQueryService.currentExecution().execution).isNull()
    }

    @Test
    fun executionHistoryFiltersStartedAtBySeoulDayAndUsesTargetSnapshot() {
        val executedOn = LocalDate.of(2026, 8, 15)
        val executionStartedAt = Instant.parse("2026-08-14T16:00:00Z")
        val execution = DailyMarketDataBatchExecution(
            101L, "BINANCE:ALL", executionStartedAt
        )
        ReflectionTestUtils.setField(execution, "id", 11L)
        execution.planTargets(1, executionStartedAt.plusSeconds(1))
        val run = DailyMarketDataRun(
            LocalDate.of(2026, 8, 13), "BINANCE:ALL", 3, 6, 3, 3
        )
        ReflectionTestUtils.setField(run, "id", 20L)
        val target = DailyMarketDataBatchExecutionTarget(
            execution,
            run.targetDay!!,
            run,
            DailyMarketDataTargetSelectionReason.BACKLOG
        )
        target.start(Instant.parse("2026-08-14T16:01:00Z"))
        target.complete(
            run,
            DailyMarketDataBatchExecutionTargetStatus.COMPLETED,
            Instant.parse("2026-08-14T16:11:15Z")
        )
        val request = PageRequest.of(0, 20)
        org.mockito.kotlin.whenever(
            batchExecutionRepository
                .findAllByStartedAtGreaterThanEqualAndStartedAtLessThanOrderByStartedAtDescIdDesc(
                    Instant.parse("2026-08-14T15:00:00Z"),
                    Instant.parse("2026-08-15T15:00:00Z"),
                    request
                )
        ).thenReturn(
            PageImpl<DailyMarketDataBatchExecution>(
                java.util.List.of<DailyMarketDataBatchExecution>(execution),
                request,
                1
            )
        )
        org.mockito.kotlin.whenever(
            batchExecutionTargetRepository.findAllByBatchExecutionIdInOrderByTargetDayAsc(
                mutableListOf<Long>(11L)
            )
        )
            .thenReturn(java.util.List.of<DailyMarketDataBatchExecutionTarget>(target))

        val result = executionQueryService.executions(executedOn, 1, 20)

        Assertions.assertThat<BatchExecutionSummary?>(result.items).singleElement()
            .satisfies(ThrowingConsumer { item: BatchExecutionSummary ->
                Assertions.assertThat(item.batchExecutionId).isEqualTo(101L)
                Assertions.assertThat(item.plannedTargetCount).isEqualTo(1)
                Assertions.assertThat<BatchExecutionTargetSummary?>(item.targets).singleElement()
                    .satisfies(ThrowingConsumer { targetItem: BatchExecutionTargetSummary ->
                        Assertions.assertThat(targetItem.runId).isEqualTo(20L)
                        Assertions.assertThat(targetItem.selectionReason).isEqualTo("BACKLOG")
                        Assertions.assertThat(targetItem.durationMs).isEqualTo(615000L)
                    })
            })
    }

    @Test
    fun unfinishedSymbolGroupIsAppliedBeforePagination() {
        val run = DailyMarketDataRun(
            LocalDate.of(2026, 8, 16), "scope", 3, 6, 3, 3
        )
        ReflectionTestUtils.setField(run, "id", 10L)
        val request = PageRequest.of(1, 5)
        org.mockito.kotlin.whenever(runRepository.findById(10L))
            .thenReturn(Optional.of<DailyMarketDataRun>(run))
        org.mockito.kotlin.whenever(
            symbolRunRepository.searchAdminRuns(
                10L,
                null,
                "UNFINISHED",
                null,
                "",
                request
            )
        )
            .thenReturn(PageImpl<DailyMarketDataSymbolRun>(mutableListOf<DailyMarketDataSymbolRun>(), request, 17))

        val result = runQueryService.symbolRuns(
            10L, null, AdminSymbolRunStatusGroup.UNFINISHED, null, null, 2, 5
        )

        Assertions.assertThat(result.pagination!!.page).isEqualTo(2)
        Assertions.assertThat(result.pagination.totalElements).isEqualTo(17)
        Mockito.verify<DailyMarketDataSymbolRunRepository>(symbolRunRepository)
            .searchAdminRuns(10L, null, "UNFINISHED", null, "", request)
    }

    @Test
    fun lifecycleEventSummaryCountsStoredTargetDayEvents() {
        val targetDay = LocalDate.of(2026, 8, 16)
        val newCount: DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount =
            Mockito.mock<DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount>(
                DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount::class.java
            )
        val completedCount: DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount =
            Mockito.mock<DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount>(
                DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount::class.java
            )
        org.mockito.kotlin.whenever(newCount.eventType).thenReturn(
            DailyMarketDataSymbolLifecycleEventType.NEW
        )
        org.mockito.kotlin.whenever(newCount.count).thenReturn(2L)
        org.mockito.kotlin.whenever(completedCount.eventType)
            .thenReturn(DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED)
        org.mockito.kotlin.whenever(completedCount.count).thenReturn(1L)
        org.mockito.kotlin.whenever(
            lifecycleEventRepository.countByTargetDay(targetDay)
        )
            .thenReturn(
                java.util.List.of<DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount>(
                    newCount,
                    completedCount
                )
            )

        val result = lifecycleQueryService.lifecycleEventSummary(targetDay)

        Assertions.assertThat(result.targetDay).isEqualTo(targetDay)
        Assertions.assertThat(result.newSymbolCount).isEqualTo(2)
        Assertions.assertThat(result.unsupportedCompletedCount).isEqualTo(1)
    }

    @Test
    fun lifecycleEventSummaryCountsAllTargetDaysWhenTargetDayIsMissing() {
        val newCount: DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount =
            Mockito.mock<DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount>(
                DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount::class.java
            )
        val completedCount: DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount =
            Mockito.mock<DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount>(
                DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount::class.java
            )
        org.mockito.kotlin.whenever(newCount.eventType).thenReturn(
            DailyMarketDataSymbolLifecycleEventType.NEW
        )
        org.mockito.kotlin.whenever(newCount.count).thenReturn(5L)
        org.mockito.kotlin.whenever(completedCount.eventType)
            .thenReturn(DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED)
        org.mockito.kotlin.whenever(completedCount.count).thenReturn(2L)
        org.mockito.kotlin.whenever(
            lifecycleEventRepository.countAllByEventType()
        )
            .thenReturn(
                java.util.List.of<DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount>(
                    newCount,
                    completedCount
                )
            )

        val result = lifecycleQueryService.lifecycleEventSummary(null)

        Assertions.assertThat(result.targetDay).isNull()
        Assertions.assertThat(result.newSymbolCount).isEqualTo(5)
        Assertions.assertThat(result.unsupportedCompletedCount).isEqualTo(2)
        Mockito.verify<DailyMarketDataSymbolLifecycleEventRepository>(lifecycleEventRepository).countAllByEventType()
    }

    @Test
    fun lifecycleEventListReturnsStoredRunAndTargetDay() {
        val targetDay = LocalDate.of(2026, 8, 16)
        val run = DailyMarketDataRun(targetDay, "scope", 3, 6, 3, 3)
        ReflectionTestUtils.setField(run, "id", 10L)
        val symbol = MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        )
        ReflectionTestUtils.setField(symbol, "id", 100L)
        val event = DailyMarketDataSymbolLifecycleEvent(
            DailyMarketDataSymbolLifecycleEventType.NEW,
            run,
            symbol,
            Instant.parse("2026-08-17T00:30:00Z"),
            null
        )
        ReflectionTestUtils.setField(event, "id", 1L)
        val request = PageRequest.of(0, 20)
        org.mockito.kotlin.whenever(
            lifecycleEventRepository.findAdminEvents(
                targetDay,
                null,
                request
            )
        )
            .thenReturn(
                PageImpl<DailyMarketDataSymbolLifecycleEvent>(
                    java.util.List.of<DailyMarketDataSymbolLifecycleEvent>(
                        event
                    ), request, 1
                )
            )

        val result = lifecycleQueryService.lifecycleEvents(
            targetDay, AdminSymbolLifecycleEventType.ALL, 1, 20
        )

        Assertions.assertThat<SymbolLifecycleEventItem?>(result.items).singleElement()
            .satisfies(ThrowingConsumer { item: SymbolLifecycleEventItem ->
                Assertions.assertThat(item.eventId).isEqualTo(1L)
                Assertions.assertThat(item.targetDay).isEqualTo(targetDay)
                Assertions.assertThat(item.runId).isEqualTo(10L)
                Assertions.assertThat(item.symbolId).isEqualTo(100L)
                Assertions.assertThat(item.eventType).isEqualTo("NEW")
            })
    }

    @Test
    fun lifecycleEventListQueriesAllTargetDaysInLatestOrderWhenTargetDayIsMissing() {
        val storedTargetDay = LocalDate.of(2026, 8, 16)
        val run = DailyMarketDataRun(storedTargetDay, "scope", 3, 6, 3, 3)
        ReflectionTestUtils.setField(run, "id", 10L)
        val symbol = MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        )
        ReflectionTestUtils.setField(symbol, "id", 100L)
        val event = DailyMarketDataSymbolLifecycleEvent(
            DailyMarketDataSymbolLifecycleEventType.NEW,
            run,
            symbol,
            Instant.parse("2026-08-17T00:30:00Z"),
            null
        )
        ReflectionTestUtils.setField(event, "id", 1L)
        val request = PageRequest.of(0, 20)
        org.mockito.kotlin.whenever(
            lifecycleEventRepository.findAllAdminEvents(
                null,
                request
            )
        )
            .thenReturn(
                PageImpl<DailyMarketDataSymbolLifecycleEvent>(
                    java.util.List.of<DailyMarketDataSymbolLifecycleEvent>(
                        event
                    ), request, 1
                )
            )

        val result = lifecycleQueryService.lifecycleEvents(
            null, AdminSymbolLifecycleEventType.ALL, 1, 20
        )

        Assertions.assertThat(result.targetDay).isNull()
        Assertions.assertThat<SymbolLifecycleEventItem?>(result.items).singleElement()
            .satisfies(ThrowingConsumer { item: SymbolLifecycleEventItem ->
                Assertions.assertThat(item.targetDay).isEqualTo(storedTargetDay)
                Assertions.assertThat(item.runId).isEqualTo(10L)
            })
        Mockito.verify<DailyMarketDataSymbolLifecycleEventRepository>(lifecycleEventRepository)
            .findAllAdminEvents(null, request)
    }

    private fun lifecycleItem(category: String?): AdminMarketSymbolLifecycleRepository.LifecycleItem {
        return AdminMarketSymbolLifecycleRepository.LifecycleItem(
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
        )
    }
}
