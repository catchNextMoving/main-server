package wcwdfu.weasel.admin.batch.api

import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ManualBatchRequestSummary
import wcwdfu.weasel.admin.batch.service.AdminBatchApiException
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionTargetSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.CurrentBatchExecution
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.CurrentJobExecutions
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.Pagination
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventItem
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunPage
import wcwdfu.weasel.admin.batch.service.AdminActorResolver
import wcwdfu.weasel.admin.batch.service.AdminBatchExecutionQueryService
import wcwdfu.weasel.admin.batch.service.AdminCommonBatchExecutionQueryService
import wcwdfu.weasel.admin.batch.service.AdminHistoricalRecoveryQueryService
import wcwdfu.weasel.admin.batch.service.AdminBatchQueryService
import wcwdfu.weasel.admin.batch.service.AdminManualDailyBatchService
import wcwdfu.weasel.admin.batch.service.AdminSymbolLifecycleEventType
import wcwdfu.weasel.admin.batch.service.AdminSymbolLifecycleQueryService
import wcwdfu.weasel.admin.batch.service.AdminSymbolRunStatusGroup

import org.hamcrest.Matchers
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import wcwdfu.weasel.admin.batch.api.request.AdminManualMonthlyRecoveryRequest
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.*
import wcwdfu.weasel.admin.batch.service.*
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode
import wcwdfu.weasel.market.symbol.domain.MarketType
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant
import java.time.LocalDate

@Tag("medium")
class AdminBatchControllerContractTest {
    private val actorResolver: AdminActorResolver = Mockito.mock<AdminActorResolver>(AdminActorResolver::class.java)
    private val queryService: AdminBatchQueryService =
        Mockito.mock<AdminBatchQueryService>(AdminBatchQueryService::class.java)
    private val executionQueryService: AdminBatchExecutionQueryService =
        Mockito.mock<AdminBatchExecutionQueryService>(AdminBatchExecutionQueryService::class.java)
    private val commonExecutionQueryService: AdminCommonBatchExecutionQueryService =
        Mockito.mock<AdminCommonBatchExecutionQueryService>(AdminCommonBatchExecutionQueryService::class.java)
    private val historicalRecoveryQueryService: AdminHistoricalRecoveryQueryService? =
        Mockito.mock<AdminHistoricalRecoveryQueryService>(AdminHistoricalRecoveryQueryService::class.java)
    private val lifecycleQueryService: AdminSymbolLifecycleQueryService =
        Mockito.mock<AdminSymbolLifecycleQueryService>(AdminSymbolLifecycleQueryService::class.java)
    private val manualBatchService: AdminManualDailyBatchService =
        Mockito.mock<AdminManualDailyBatchService>(AdminManualDailyBatchService::class.java)
    private val mockMvc = MockMvcBuilders.standaloneSetup(
        AdminBatchController(
            actorResolver,
            queryService,
            executionQueryService,
            commonExecutionQueryService,
            historicalRecoveryQueryService!!,
            lifecycleQueryService,
            manualBatchService
        )
    ).setCustomArgumentResolvers(AuthenticationPrincipalArgumentResolver())
        .setControllerAdvice(AdminBatchApiExceptionHandler())
        .build()

    @Test
    @kotlin.Throws(Exception::class)
    fun currentExecutionReturnsExplicitNullWhenNoJobIsRunning() {
        org.mockito.kotlin.whenever(executionQueryService.currentExecution())
            .thenReturn(CurrentBatchExecution(null))

        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/admin/batch/binance/executions/current"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.execution").isEmpty())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun monthlyRecoveryEndpointReturnsAcceptedRequestAndSharedReadEndpointsExposeMonth() {
        val actor: UserAccount? = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(actorResolver.requireAdmin(null)).thenReturn(actor)
        val response = ManualBatchRequestSummary(
            41L,
            "MONTHLY",
            null,
            "2023-07",
            mutableListOf<String>("SPOT"),
            "ALL",
            mutableListOf<String>(),
            mutableListOf<String>("5m", "1h", "1d"),
            mutableListOf<String>("5m", "15m", "30m"),
            mutableListOf<String>("USDT"),
            "LAUNCH_REQUESTED",
            "admin@example.com",
            "repair",
            null,
            "SYSTEMD_SOCKET",
            "START_REQUESTED",
            Instant.parse("2026-08-20T00:00:00Z"),
            Instant.parse("2026-08-20T00:00:00Z"),
            null,
            null
        )
        org.mockito.kotlin.whenever(
            manualBatchService.createMonthly(
                org.mockito.kotlin.anyOrNull<AdminManualMonthlyRecoveryRequest>(),
                org.mockito.kotlin.eq(requireNotNull(actor))
            )
        ).thenReturn(response)
        org.mockito.kotlin.whenever(manualBatchService.get(41L)).thenReturn(response)

        mockMvc.perform(
            MockMvcRequestBuilders.post("/api/v1/admin/batch/binance/historical-recovery/manual-requests")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"targetMonth":"2023-07","marketTypes":["SPOT"],"symbolSelectionMode":"ALL","reason":"repair"}"""
                )
        )
            .andExpect(MockMvcResultMatchers.status().isAccepted())
            .andExpect(MockMvcResultMatchers.jsonPath("$.requestId").value(41))
            .andExpect(MockMvcResultMatchers.jsonPath("$.periodType").value("MONTHLY"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.targetMonth").value("2023-07"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.targetDay").isEmpty())
            .andExpect(MockMvcResultMatchers.jsonPath("$.status").value("LAUNCH_REQUESTED"))
        Mockito.verify<AdminManualDailyBatchService>(manualBatchService).createMonthly(
            AdminManualMonthlyRecoveryRequest(
                "2023-07", java.util.List.of<MarketType>(MarketType.SPOT),
                DailyMarketDataManualSymbolSelectionMode.ALL, null, "repair"
            ), actor
        )

        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/admin/batch/binance/manual-requests/41"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.targetMonth").value("2023-07"))
    }

    @ParameterizedTest
    @ValueSource(ints = [401, 403])
    @kotlin.Throws(Exception::class)
    fun monthlyRecoveryRequiresAdministratorBeforeCreatingRequest(statusCode: Int) {
        org.mockito.kotlin.whenever(actorResolver.requireAdmin(null)).thenThrow(
            AdminBatchApiException(
                HttpStatus.valueOf(statusCode), "ADMIN_PERMISSION_REQUIRED", "admin required"
            )
        )

        mockMvc.perform(
            MockMvcRequestBuilders.post("/api/v1/admin/batch/binance/historical-recovery/manual-requests")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetMonth\":\"2023-07\",\"symbolSelectionMode\":\"ALL\"}")
        )
            .andExpect(MockMvcResultMatchers.status().`is`(statusCode))

        Mockito.verifyNoInteractions(manualBatchService)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun monthlyRecoveryRejectsUnknownMarketJson() {
        mockMvc.perform(
            MockMvcRequestBuilders.post("/api/v1/admin/batch/binance/historical-recovery/manual-requests")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetMonth\":\"2023-07\",\"marketTypes\":[\"OTHER\"]}")
        )
            .andExpect(MockMvcResultMatchers.status().isBadRequest())
        Mockito.verifyNoInteractions(manualBatchService)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun executionHistoryUsesKstExecutionDateAndReturnsTargetSnapshot() {
        val executedOn = LocalDate.of(2026, 8, 15)
        val target = BatchExecutionTargetSummary(
            LocalDate.of(2026, 7, 23), 10L, "COMPLETED", "REQUESTED",
            Instant.parse("2026-08-15T01:00:00Z"), Instant.parse("2026-08-15T01:10:15Z"), 615000L
        )
        val execution = BatchExecutionSummary(
            1L, "BINANCE:ALL", "COMPLETED", null, null, 1, 1,
            Instant.parse("2026-08-15T01:00:00Z"), Instant.parse("2026-08-15T01:10:15Z"), 615000L,
            java.util.List.of<BatchExecutionTargetSummary>(target)
        )
        org.mockito.kotlin.whenever(executionQueryService.executions(executedOn, 1, 20)).thenReturn(
            BatchExecutionPage(java.util.List.of<BatchExecutionSummary>(execution), Pagination(1, 20, 1, 1))
        )

        mockMvc.perform(
            MockMvcRequestBuilders.get("/api/v1/admin/batch/binance/executions")
                .param("executedOn", "2026-08-15").param("page", "1").param("size", "20")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].batchExecutionId").value(1))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].targets[0].selectionReason").value("REQUESTED"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].targets[0].durationMs").value(615000))
        Mockito.verify<AdminBatchExecutionQueryService>(executionQueryService).executions(executedOn, 1, 20)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun commonJobExecutionEndpointsExposeAllJobTypesWithoutChangingDailyEndpoints() {
        val execution = JobExecutionSummary(
            77L,
            "runHistoricalMonthRecoveryJob",
            "HISTORICAL_MONTH_RECOVERY",
            "RECOVERY",
            "MANUAL",
            "COMPLETED",
            "COMPLETED_WITH_WARNINGS",
            true,
            null,
            Instant.parse("2026-08-20T01:00:00Z"),
            Instant.parse("2026-08-20T01:00:00Z"),
            Instant.parse("2026-08-20T01:10:00Z"),
            Instant.parse("2026-08-20T01:10:00Z"),
            600000L,
            1,
            1,
            null,
            0,
            0,
            0,
            0,
            java.util.Map.of<String, Number>("failedTaskCount", 1),
            "COMPLETED",
            null,
            java.util.Map.of<String, String>("targetMonth", "2018-01")
        )
        org.mockito.kotlin.whenever(commonExecutionQueryService.executions(null, null, null, 1, 20)).thenReturn(
            JobExecutionPage(java.util.List.of<JobExecutionSummary>(execution), Pagination(1, 20, 1, 1))
        )
        org.mockito.kotlin.whenever(commonExecutionQueryService.currentExecutions())
            .thenReturn(CurrentJobExecutions(mutableListOf<JobExecutionSummary>()))

        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/admin/batch/binance/job-executions"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].jobType").value("HISTORICAL_MONTH_RECOVERY"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].effectiveStatus").value("COMPLETED_WITH_WARNINGS"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].metricsAvailable").value(true))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].metricsErrorCode").doesNotExist())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].metrics.failedTaskCount").value(1))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].parameters.targetMonth").value("2018-01"))

        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/admin/batch/binance/job-executions/current"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items").isArray())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun runListReturnsOnlyTheProjectedLatestTargetDuration() {
        org.mockito.kotlin.whenever(queryService.runs(null, null, 1, 20)).thenReturn(
            DailyRunPage(
                java.util.List.of<DailyRunSummary>(dailyRunSummary(705000L)),
                Pagination(1, 20, 1, 1)
            )
        )

        mockMvc.perform(
            MockMvcRequestBuilders.get("/api/v1/admin/batch/binance/runs")
                .param("page", "1")
                .param("size", "20")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].targetDurationMs").value(705000))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].targetStartedAt").doesNotExist())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].targetCompletedAt").doesNotExist())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].batchExecutionId").doesNotExist())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun symbolTimelineExposesMeasuredDurationsAndPreservesUnknownValues() {
        val measured = StageTimeline(
            null, null, null, null, Instant.parse("2026-09-14T00:00:00Z"),
            Instant.parse("2026-09-14T00:00:03Z"), 100L, 500L, 2000L
        )
        org.mockito.kotlin.whenever(queryService.symbolRun(1L)).thenReturn(
            DailySymbolRunDetail(null, measured, mutableListOf<ExpectedFile>())
        )
        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/admin/batch/binance/symbol-runs/1"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.timeline.featurePreparationDurationMs").value(100))
            .andExpect(MockMvcResultMatchers.jsonPath("$.timeline.featureQueueDurationMs").value(500))
            .andExpect(MockMvcResultMatchers.jsonPath("$.timeline.featureWriteDurationMs").value(2000))
            .andExpect(MockMvcResultMatchers.jsonPath("$.timeline.featureCompletedAt").value("2026-09-14T00:00:03Z"))
        val unknown = StageTimeline(
            null, null, null, null, null, null
        )
        org.mockito.kotlin.whenever(queryService.symbolRun(2L)).thenReturn(
            DailySymbolRunDetail(null, unknown, mutableListOf<ExpectedFile>())
        )
        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/admin/batch/binance/symbol-runs/2"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(
                MockMvcResultMatchers.jsonPath("$.timeline.featurePreparationDurationMs")
                    .value<Any>(Matchers.nullValue())
            )
            .andExpect(
                MockMvcResultMatchers.jsonPath("$.timeline.featureQueueDurationMs").value<Any>(Matchers.nullValue())
            )
            .andExpect(
                MockMvcResultMatchers.jsonPath("$.timeline.featureWriteDurationMs").value<Any>(Matchers.nullValue())
            )
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun currentLifecycleSummaryHasNoNewOrObservedOnField() {
        org.mockito.kotlin.whenever(lifecycleQueryService.lifecycleSummary("crypto", "BINANCE")).thenReturn(
            SymbolLifecycleSummary(
                Instant.parse("2026-08-17T01:00:00Z"), "Asia/Seoul", 10, 3, 2, 1
            )
        )

        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/admin/batch/binance/symbol-lifecycle/current/summary"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.asOf").value("2026-08-17T01:00:00Z"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.observationZone").value("Asia/Seoul"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.activeSymbolCount").value(10))
            .andExpect(MockMvcResultMatchers.jsonPath("$.notTradingSymbolCount").value(3))
            .andExpect(MockMvcResultMatchers.jsonPath("$.newSymbolCount").doesNotExist())
            .andExpect(MockMvcResultMatchers.jsonPath("$.observedOn").doesNotExist())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun lifecycleEventEndpointsUseExplicitUtcTargetDay() {
        val targetDay = LocalDate.of(2026, 8, 16)
        org.mockito.kotlin.whenever(lifecycleQueryService.lifecycleEventSummary(targetDay)).thenReturn(
            SymbolLifecycleEventSummary(targetDay, 2, 1)
        )
        val item = SymbolLifecycleEventItem(
            1L, "NEW", targetDay, 10L, 100L, "BINANCE", "SPOT", "BTCUSDT", "BTC/USDT",
            Instant.parse("2026-08-17T00:30:00Z"), null
        )
        org.mockito.kotlin.whenever(
            lifecycleQueryService.lifecycleEvents(
                targetDay,
                AdminSymbolLifecycleEventType.ALL,
                1,
                20
            )
        )
            .thenReturn(
                SymbolLifecycleEventPage(
                    targetDay, "ALL", java.util.List.of<SymbolLifecycleEventItem>(item), Pagination(1, 20, 1, 1)
                )
            )

        mockMvc.perform(
            MockMvcRequestBuilders.get("/api/v1/admin/batch/binance/symbol-lifecycle/events/summary")
                .param("targetDay", "2026-08-16")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.targetDay").value("2026-08-16"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.newSymbolCount").value(2))
            .andExpect(MockMvcResultMatchers.jsonPath("$.unsupportedCompletedCount").value(1))

        mockMvc.perform(
            MockMvcRequestBuilders.get("/api/v1/admin/batch/binance/symbol-lifecycle/events")
                .param("targetDay", "2026-08-16")
                .param("eventType", "ALL")
                .param("page", "1")
                .param("size", "20")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].runId").value(10))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].targetDay").value("2026-08-16"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].eventType").value("NEW"))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun lifecycleEventEndpointsAllowAllTargetDays() {
        org.mockito.kotlin.whenever(lifecycleQueryService.lifecycleEventSummary(null)).thenReturn(
            SymbolLifecycleEventSummary(null, 5, 2)
        )
        org.mockito.kotlin.whenever(
            lifecycleQueryService.lifecycleEvents(
                null,
                AdminSymbolLifecycleEventType.ALL,
                1,
                20
            )
        )
            .thenReturn(
                SymbolLifecycleEventPage(
                    null, "ALL", mutableListOf<SymbolLifecycleEventItem>(), Pagination(1, 20, 7, 1)
                )
            )

        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/admin/batch/binance/symbol-lifecycle/events/summary"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.targetDay").isEmpty())
            .andExpect(MockMvcResultMatchers.jsonPath("$.newSymbolCount").value(5))
            .andExpect(MockMvcResultMatchers.jsonPath("$.unsupportedCompletedCount").value(2))

        mockMvc.perform(
            MockMvcRequestBuilders.get("/api/v1/admin/batch/binance/symbol-lifecycle/events")
                .param("eventType", "ALL")
                .param("page", "1")
                .param("size", "20")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.targetDay").isEmpty())
            .andExpect(MockMvcResultMatchers.jsonPath("$.pagination.totalElements").value(7))

        Mockito.verify<AdminSymbolLifecycleQueryService>(lifecycleQueryService).lifecycleEventSummary(null)
        Mockito.verify<AdminSymbolLifecycleQueryService>(lifecycleQueryService)
            .lifecycleEvents(null, AdminSymbolLifecycleEventType.ALL, 1, 20)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun unfinishedStatusGroupIsForwardedToSymbolQuery() {
        org.mockito.kotlin.whenever(
            queryService.symbolRuns(
                10L, null, AdminSymbolRunStatusGroup.UNFINISHED, null, null, 1, 20
            )
        ).thenReturn(
            DailySymbolRunPage(
                10L, mutableListOf<DailySymbolRunSummary>(), Pagination(1, 20, 7, 1)
            )
        )

        mockMvc.perform(
            MockMvcRequestBuilders.get("/api/v1/admin/batch/binance/runs/10/symbols")
                .param("statusGroup", "UNFINISHED")
                .param("page", "1")
                .param("size", "20")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.pagination.totalElements").value(7))
        Mockito.verify<AdminBatchQueryService>(queryService).symbolRuns(
            10L, null, AdminSymbolRunStatusGroup.UNFINISHED, null, null, 1, 20
        )
    }

    private fun dailyRunSummary(targetDurationMs: Long?): DailyRunSummary {
        return DailyRunSummary(
            10L,
            LocalDate.of(2026, 8, 16),
            "BINANCE:ALL",
            "COMPLETED",
            targetDurationMs,
            1,
            3,
            6,
            3,
            3,
            3,
            0,
            0,
            3,
            0,
            305175L,
            167052,
            20000L,
            20000L,
            5248L,
            25248L,
            497475L,
            null,
            null,
            null,
            null,
            null,
            null,
            Instant.parse("2026-08-17T00:12:00Z"),
            null,
            Instant.parse("2026-08-17T00:00:00Z"),
            Instant.parse("2026-08-17T00:12:00Z")
        )
    }
}
