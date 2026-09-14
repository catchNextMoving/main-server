package wcwdfu.weasel.admin.batch.api;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import wcwdfu.weasel.admin.batch.api.request.AdminManualMonthlyRecoveryRequest;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ManualBatchRequestSummary;
import wcwdfu.weasel.admin.batch.service.AdminBatchApiException;
import wcwdfu.weasel.user.account.domain.UserAccount;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionTargetSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.CurrentBatchExecution;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.CurrentJobExecutions;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.Pagination;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventItem;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunPage;
import wcwdfu.weasel.admin.batch.service.AdminActorResolver;
import wcwdfu.weasel.admin.batch.service.AdminBatchExecutionQueryService;
import wcwdfu.weasel.admin.batch.service.AdminCommonBatchExecutionQueryService;
import wcwdfu.weasel.admin.batch.service.AdminHistoricalRecoveryQueryService;
import wcwdfu.weasel.admin.batch.service.AdminBatchQueryService;
import wcwdfu.weasel.admin.batch.service.AdminManualDailyBatchService;
import wcwdfu.weasel.admin.batch.service.AdminSymbolLifecycleEventType;
import wcwdfu.weasel.admin.batch.service.AdminSymbolLifecycleQueryService;
import wcwdfu.weasel.admin.batch.service.AdminSymbolRunStatusGroup;

@Tag("medium")
class AdminBatchControllerContractTest {

    private final AdminActorResolver actorResolver = mock(AdminActorResolver.class);
    private final AdminBatchQueryService queryService = mock(AdminBatchQueryService.class);
    private final AdminBatchExecutionQueryService executionQueryService =
        mock(AdminBatchExecutionQueryService.class);
    private final AdminCommonBatchExecutionQueryService commonExecutionQueryService =
        mock(AdminCommonBatchExecutionQueryService.class);
    private final AdminHistoricalRecoveryQueryService historicalRecoveryQueryService =
        mock(AdminHistoricalRecoveryQueryService.class);
    private final AdminSymbolLifecycleQueryService lifecycleQueryService =
        mock(AdminSymbolLifecycleQueryService.class);
    private final AdminManualDailyBatchService manualBatchService = mock(AdminManualDailyBatchService.class);
    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new AdminBatchController(
        actorResolver,
        queryService,
        executionQueryService,
        commonExecutionQueryService,
        historicalRecoveryQueryService,
        lifecycleQueryService,
        manualBatchService
    )).setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
        .setControllerAdvice(new AdminBatchApiExceptionHandler())
        .build();

    @Test
    void currentExecutionReturnsExplicitNullWhenNoJobIsRunning() throws Exception {
        when(executionQueryService.currentExecution()).thenReturn(new CurrentBatchExecution(null));

        mockMvc.perform(get("/api/v1/admin/batch/binance/executions/current"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.execution").isEmpty());
    }

    @Test
    void monthlyRecoveryEndpointReturnsAcceptedRequestAndSharedReadEndpointsExposeMonth() throws Exception {
        var actor = mock(UserAccount.class);
        when(actorResolver.requireAdmin(null)).thenReturn(actor);
        var response = new ManualBatchRequestSummary(
            41L, "MONTHLY", null, "2023-07", List.of("SPOT"), "ALL", List.of(),
            List.of("5m", "1h", "1d"), List.of("5m", "15m", "30m"), List.of("USDT"),
            "LAUNCH_REQUESTED", "admin@example.com", "repair", null, "SYSTEMD_SOCKET", "START_REQUESTED",
            Instant.parse("2026-08-20T00:00:00Z"), Instant.parse("2026-08-20T00:00:00Z"), null, null
        );
        when(manualBatchService.createMonthly(any(), eq(actor))).thenReturn(response);
        when(manualBatchService.get(41L)).thenReturn(response);

        mockMvc.perform(post("/api/v1/admin/batch/binance/historical-recovery/manual-requests")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"targetMonth":"2023-07","marketTypes":["SPOT"],"symbolSelectionMode":"ALL","reason":"repair"}
                    """))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.requestId").value(41))
            .andExpect(jsonPath("$.periodType").value("MONTHLY"))
            .andExpect(jsonPath("$.targetMonth").value("2023-07"))
            .andExpect(jsonPath("$.targetDay").isEmpty())
            .andExpect(jsonPath("$.status").value("LAUNCH_REQUESTED"));
        verify(manualBatchService).createMonthly(new AdminManualMonthlyRecoveryRequest(
            "2023-07", List.of(wcwdfu.weasel.market.symbol.domain.MarketType.SPOT),
            wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode.ALL, null, "repair"
        ), actor);

        mockMvc.perform(get("/api/v1/admin/batch/binance/manual-requests/41"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.targetMonth").value("2023-07"));
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void monthlyRecoveryRequiresAdministratorBeforeCreatingRequest(int statusCode) throws Exception {
        when(actorResolver.requireAdmin(null)).thenThrow(new AdminBatchApiException(
            HttpStatus.valueOf(statusCode), "ADMIN_PERMISSION_REQUIRED", "admin required"
        ));

        mockMvc.perform(post("/api/v1/admin/batch/binance/historical-recovery/manual-requests")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetMonth\":\"2023-07\",\"symbolSelectionMode\":\"ALL\"}"))
            .andExpect(status().is(statusCode));

        verifyNoInteractions(manualBatchService);
    }

    @Test
    void monthlyRecoveryRejectsUnknownMarketJson() throws Exception {
        mockMvc.perform(post("/api/v1/admin/batch/binance/historical-recovery/manual-requests")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetMonth\":\"2023-07\",\"marketTypes\":[\"OTHER\"]}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(manualBatchService);
    }

    @Test
    void executionHistoryUsesKstExecutionDateAndReturnsTargetSnapshot() throws Exception {
        LocalDate executedOn = LocalDate.of(2026, 8, 15);
        BatchExecutionTargetSummary target = new BatchExecutionTargetSummary(
            LocalDate.of(2026, 7, 23), 10L, "COMPLETED", "REQUESTED",
            Instant.parse("2026-08-15T01:00:00Z"), Instant.parse("2026-08-15T01:10:15Z"), 615_000L
        );
        BatchExecutionSummary execution = new BatchExecutionSummary(
            1L, "BINANCE:ALL", "COMPLETED", null, null, 1, 1,
            Instant.parse("2026-08-15T01:00:00Z"), Instant.parse("2026-08-15T01:10:15Z"), 615_000L,
            List.of(target)
        );
        when(executionQueryService.executions(executedOn, 1, 20)).thenReturn(
            new BatchExecutionPage(List.of(execution), new Pagination(1, 20, 1, 1))
        );

        mockMvc.perform(get("/api/v1/admin/batch/binance/executions")
                .param("executedOn", "2026-08-15").param("page", "1").param("size", "20"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].batchExecutionId").value(1))
            .andExpect(jsonPath("$.items[0].targets[0].selectionReason").value("REQUESTED"))
            .andExpect(jsonPath("$.items[0].targets[0].durationMs").value(615000));
        verify(executionQueryService).executions(executedOn, 1, 20);
    }

    @Test
    void commonJobExecutionEndpointsExposeAllJobTypesWithoutChangingDailyEndpoints() throws Exception {
        JobExecutionSummary execution = new JobExecutionSummary(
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
            600_000L,
            1,
            1,
            null,
            0,
            0,
            0,
            0,
            java.util.Map.of("failedTaskCount", 1),
            "COMPLETED",
            null,
            java.util.Map.of("targetMonth", "2018-01")
        );
        when(commonExecutionQueryService.executions(null, null, null, 1, 20)).thenReturn(
            new JobExecutionPage(List.of(execution), new Pagination(1, 20, 1, 1))
        );
        when(commonExecutionQueryService.currentExecutions()).thenReturn(new CurrentJobExecutions(List.of()));

        mockMvc.perform(get("/api/v1/admin/batch/binance/job-executions"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].jobType").value("HISTORICAL_MONTH_RECOVERY"))
            .andExpect(jsonPath("$.items[0].effectiveStatus").value("COMPLETED_WITH_WARNINGS"))
            .andExpect(jsonPath("$.items[0].metricsAvailable").value(true))
            .andExpect(jsonPath("$.items[0].metricsErrorCode").doesNotExist())
            .andExpect(jsonPath("$.items[0].metrics.failedTaskCount").value(1))
            .andExpect(jsonPath("$.items[0].parameters.targetMonth").value("2018-01"));

        mockMvc.perform(get("/api/v1/admin/batch/binance/job-executions/current"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items").isArray());
    }

    @Test
    void runListReturnsOnlyTheProjectedLatestTargetDuration() throws Exception {
        when(queryService.runs(null, null, 1, 20)).thenReturn(new DailyRunPage(
            List.of(dailyRunSummary(705_000L)),
            new Pagination(1, 20, 1, 1)
        ));

        mockMvc.perform(get("/api/v1/admin/batch/binance/runs")
                .param("page", "1")
                .param("size", "20"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].targetDurationMs").value(705000))
            .andExpect(jsonPath("$.items[0].targetStartedAt").doesNotExist())
            .andExpect(jsonPath("$.items[0].targetCompletedAt").doesNotExist())
            .andExpect(jsonPath("$.items[0].batchExecutionId").doesNotExist());
    }

    @Test
    void symbolTimelineExposesMeasuredDurationsAndPreservesUnknownValues() throws Exception {
        var measured = new wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.StageTimeline(
            null, null, null, null, Instant.parse("2026-09-14T00:00:00Z"),
            Instant.parse("2026-09-14T00:00:03Z"), 100L, 500L, 2000L);
        when(queryService.symbolRun(1L)).thenReturn(
            new wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunDetail(null, measured, List.of()));
        mockMvc.perform(get("/api/v1/admin/batch/binance/symbol-runs/1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.timeline.featurePreparationDurationMs").value(100))
            .andExpect(jsonPath("$.timeline.featureQueueDurationMs").value(500))
            .andExpect(jsonPath("$.timeline.featureWriteDurationMs").value(2000))
            .andExpect(jsonPath("$.timeline.featureCompletedAt").value("2026-09-14T00:00:03Z"));
        var unknown = new wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.StageTimeline(
            null, null, null, null, null, null);
        when(queryService.symbolRun(2L)).thenReturn(
            new wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunDetail(null, unknown, List.of()));
        mockMvc.perform(get("/api/v1/admin/batch/binance/symbol-runs/2"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.timeline.featurePreparationDurationMs").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.timeline.featureQueueDurationMs").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.timeline.featureWriteDurationMs").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void currentLifecycleSummaryHasNoNewOrObservedOnField() throws Exception {
        when(lifecycleQueryService.lifecycleSummary("crypto", "BINANCE")).thenReturn(new SymbolLifecycleSummary(
            Instant.parse("2026-08-17T01:00:00Z"), "Asia/Seoul", 10, 3, 2, 1
        ));

        mockMvc.perform(get("/api/v1/admin/batch/binance/symbol-lifecycle/current/summary"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.asOf").value("2026-08-17T01:00:00Z"))
            .andExpect(jsonPath("$.observationZone").value("Asia/Seoul"))
            .andExpect(jsonPath("$.activeSymbolCount").value(10))
            .andExpect(jsonPath("$.notTradingSymbolCount").value(3))
            .andExpect(jsonPath("$.newSymbolCount").doesNotExist())
            .andExpect(jsonPath("$.observedOn").doesNotExist());
    }

    @Test
    void lifecycleEventEndpointsUseExplicitUtcTargetDay() throws Exception {
        LocalDate targetDay = LocalDate.of(2026, 8, 16);
        when(lifecycleQueryService.lifecycleEventSummary(targetDay)).thenReturn(
            new SymbolLifecycleEventSummary(targetDay, 2, 1)
        );
        SymbolLifecycleEventItem item = new SymbolLifecycleEventItem(
            1L, "NEW", targetDay, 10L, 100L, "BINANCE", "SPOT", "BTCUSDT", "BTC/USDT",
            Instant.parse("2026-08-17T00:30:00Z"), null
        );
        when(lifecycleQueryService.lifecycleEvents(targetDay, AdminSymbolLifecycleEventType.ALL, 1, 20))
            .thenReturn(new SymbolLifecycleEventPage(
                targetDay, "ALL", List.of(item), new Pagination(1, 20, 1, 1)
            ));

        mockMvc.perform(get("/api/v1/admin/batch/binance/symbol-lifecycle/events/summary")
                .param("targetDay", "2026-08-16"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.targetDay").value("2026-08-16"))
            .andExpect(jsonPath("$.newSymbolCount").value(2))
            .andExpect(jsonPath("$.unsupportedCompletedCount").value(1));

        mockMvc.perform(get("/api/v1/admin/batch/binance/symbol-lifecycle/events")
                .param("targetDay", "2026-08-16")
                .param("eventType", "ALL")
                .param("page", "1")
                .param("size", "20"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].runId").value(10))
            .andExpect(jsonPath("$.items[0].targetDay").value("2026-08-16"))
            .andExpect(jsonPath("$.items[0].eventType").value("NEW"));
    }

    @Test
    void lifecycleEventEndpointsAllowAllTargetDays() throws Exception {
        when(lifecycleQueryService.lifecycleEventSummary(null)).thenReturn(
            new SymbolLifecycleEventSummary(null, 5, 2)
        );
        when(lifecycleQueryService.lifecycleEvents(null, AdminSymbolLifecycleEventType.ALL, 1, 20))
            .thenReturn(new SymbolLifecycleEventPage(
                null, "ALL", List.of(), new Pagination(1, 20, 7, 1)
            ));

        mockMvc.perform(get("/api/v1/admin/batch/binance/symbol-lifecycle/events/summary"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.targetDay").isEmpty())
            .andExpect(jsonPath("$.newSymbolCount").value(5))
            .andExpect(jsonPath("$.unsupportedCompletedCount").value(2));

        mockMvc.perform(get("/api/v1/admin/batch/binance/symbol-lifecycle/events")
                .param("eventType", "ALL")
                .param("page", "1")
                .param("size", "20"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.targetDay").isEmpty())
            .andExpect(jsonPath("$.pagination.totalElements").value(7));

        verify(lifecycleQueryService).lifecycleEventSummary(null);
        verify(lifecycleQueryService).lifecycleEvents(null, AdminSymbolLifecycleEventType.ALL, 1, 20);
    }

    @Test
    void unfinishedStatusGroupIsForwardedToSymbolQuery() throws Exception {
        when(queryService.symbolRuns(
            10L, null, AdminSymbolRunStatusGroup.UNFINISHED, null, null, 1, 20
        )).thenReturn(new DailySymbolRunPage(
            10L, List.of(), new Pagination(1, 20, 7, 1)
        ));

        mockMvc.perform(get("/api/v1/admin/batch/binance/runs/10/symbols")
                .param("statusGroup", "UNFINISHED")
                .param("page", "1")
                .param("size", "20"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.pagination.totalElements").value(7));
        verify(queryService).symbolRuns(
            10L, null, AdminSymbolRunStatusGroup.UNFINISHED, null, null, 1, 20
        );
    }

    private DailyRunSummary dailyRunSummary(Long targetDurationMs) {
        return new DailyRunSummary(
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
            305_175L,
            167_052,
            20_000L,
            20_000L,
            5_248L,
            25_248L,
            497_475L,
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
        );
    }
}
