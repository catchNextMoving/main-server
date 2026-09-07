package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.batch.core.repository.dao.DefaultExecutionContextSerializer;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionDetail;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoverySnapshot;
import wcwdfu.weasel.admin.batch.service.SpringBatchExecutionQueryRepository.ExecutionRow;
import wcwdfu.weasel.admin.batch.service.SpringBatchExecutionQueryRepository.ExecutionSlice;
import wcwdfu.weasel.admin.batch.service.SpringBatchExecutionQueryRepository.StepRow;

class AdminCommonBatchExecutionQueryServiceTest {

    private final SpringBatchExecutionQueryRepository repository = mock(SpringBatchExecutionQueryRepository.class);
    private final AdminBatchExecutionQueryService dailyExecutionQueryService =
        mock(AdminBatchExecutionQueryService.class);
    private final AdminHistoricalRecoveryQueryService historicalRecoveryQueryService =
        mock(AdminHistoricalRecoveryQueryService.class);
    private final AdminCommonBatchExecutionQueryService service =
        new AdminCommonBatchExecutionQueryService(
            repository,
            dailyExecutionQueryService,
            historicalRecoveryQueryService,
            new BatchExecutionContextMetricReader()
        );

    @Test
    void executionsConvertKoreanDateToUtcRangeAndPreserveUtcTimestamps() {
        LocalDateTime startedAt = LocalDateTime.of(2026, 9, 5, 11, 0);
        ExecutionRow execution = new ExecutionRow(
            58L, "runDailyMarketDataPipelineJob", "COMPLETED",
            startedAt.minusSeconds(1), startedAt, startedAt.plusSeconds(97), startedAt.plusSeconds(98),
            "COMPLETED", ""
        );
        when(repository.findExecutions(
            LocalDateTime.of(2026, 9, 4, 15, 0), LocalDateTime.of(2026, 9, 5, 15, 0),
            null, null, 0, 20
        )).thenReturn(new ExecutionSlice(List.of(execution), 1));

        JobExecutionPage result = service.executions(LocalDate.of(2026, 9, 5), null, null, 1, 20);

        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.createdAt()).isEqualTo(Instant.parse("2026-09-05T10:59:59Z"));
            assertThat(item.startedAt()).isEqualTo(Instant.parse("2026-09-05T11:00:00Z"));
            assertThat(item.completedAt()).isEqualTo(Instant.parse("2026-09-05T11:01:37Z"));
            assertThat(item.lastUpdatedAt()).isEqualTo(Instant.parse("2026-09-05T11:01:38Z"));
            assertThat(item.durationMs()).isEqualTo(97_000L);
        });
    }

    @Test
    void currentExecutionsPreserveUtcStartAndMissingCompletion() {
        LocalDateTime startedAt = LocalDateTime.of(2026, 9, 4, 15, 0);
        when(repository.findActiveExecutions()).thenReturn(List.of(new ExecutionRow(
            53L, "runDailyMarketDataPipelineJob", "STARTED",
            startedAt, startedAt, null, null, "UNKNOWN", ""
        )));

        assertThat(service.currentExecutions().items()).singleElement().satisfies(item -> {
            assertThat(item.startedAt()).isEqualTo(Instant.parse("2026-09-04T15:00:00Z"));
            assertThat(item.completedAt()).isNull();
            assertThat(item.lastUpdatedAt()).isNull();
            assertThat(item.durationMs()).isNull();
        });
    }

    @Test
    void executionsExposeEveryJobWithSafeParametersAndWarningStatus() throws Exception {
        ExecutionRow execution = execution(7L, "runHistoricalMonthRecoveryJob", "COMPLETED");
        StepRow step = step(70L, 7L, "runHistoricalMonthRecoveryStep", "COMPLETED", Map.of(
            "failedTaskCount", 2,
            "completedTaskCount", 8,
            "pendingSymbolCount", 17,
            "unpublishedInternalValue", 99
        ));
        when(repository.findExecutions(null, null, null, null, 0, 20))
            .thenReturn(new ExecutionSlice(List.of(execution), 1));
        when(repository.findParameters(List.of(7L))).thenReturn(Map.of(7L, Map.of(
            "targetMonth", "2018-01",
            "triggerType", "MANUAL",
            "secret", "must-not-be-exposed"
        )));
        when(repository.findSteps(List.of(7L))).thenReturn(Map.of(7L, List.of(step)));

        JobExecutionPage result = service.executions(null, null, null, 1, 20);

        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.jobType()).isEqualTo("HISTORICAL_MONTH_RECOVERY");
            assertThat(item.category()).isEqualTo("RECOVERY");
            assertThat(item.effectiveStatus()).isEqualTo("COMPLETED_WITH_WARNINGS");
            assertThat(item.exitMessage()).isEqualTo("실행은 종료되었으나 실패하거나 미완료된 작업이 있습니다.");
            assertThat(item.metrics()).containsEntry("failedTaskCount", 2L)
                .containsEntry("completedTaskCount", 8L)
                .containsEntry("pendingSymbolCount", 17L)
                .doesNotContainKey("unpublishedInternalValue");
            assertThat(item.parameters()).containsEntry("targetMonth", "2018-01")
                .doesNotContainKey("secret");
        });
    }

    @Test
    void executionDetailIncludesWhitelistedMetricsAndCurrentHistoricalMonthSnapshot() throws Exception {
        ExecutionRow execution = execution(8L, "runHistoricalMonthRecoveryJob", "COMPLETED");
        StepRow step = step(80L, 8L, "runHistoricalMonthRecoveryStep", "COMPLETED", Map.of(
            "completedTaskCount", 12,
            "failedTaskCount", 0
        ));
        when(repository.findExecution(8L)).thenReturn(java.util.Optional.of(execution));
        when(repository.findParameters(List.of(8L))).thenReturn(Map.of(8L, Map.of(
            "targetMonth", "2018-02",
            "triggerType", "MANUAL"
        )));
        when(repository.findSteps(List.of(8L))).thenReturn(Map.of(8L, List.of(step)));
        HistoricalRecoverySnapshot snapshot = new HistoricalRecoverySnapshot(
            "CURRENT_TARGET_MONTH_STATE", "2018-02", 12, Map.of("COMPLETED", 12L),
            36, 36, 36, 0, 1000, 500, 200, 180, 20,
            java.time.Instant.parse("2018-03-01T00:00:00Z")
        );
        when(historicalRecoveryQueryService.snapshot("runHistoricalMonthRecoveryJob", Map.of(
            "targetMonth", "2018-02",
            "triggerType", "MANUAL"
        ))).thenReturn(snapshot);

        JobExecutionDetail result = service.execution(8L);

        assertThat(result.execution().effectiveStatus()).isEqualTo("COMPLETED");
        assertThat(result.execution().exitMessage()).isEqualTo("성공하였습니다.");
        assertThat(result.execution().startedAt()).isEqualTo(Instant.parse("2026-08-20T01:00:00Z"));
        assertThat(result.steps()).singleElement().satisfies(item -> {
            assertThat(item.exitMessage()).isEqualTo("성공하였습니다.");
            assertThat(item.metrics()).containsEntry("completedTaskCount", 12);
            assertThat(item.startedAt()).isEqualTo(Instant.parse("2026-08-20T01:00:00Z"));
            assertThat(item.completedAt()).isEqualTo(Instant.parse("2026-08-20T01:10:00Z"));
            assertThat(item.lastUpdatedAt()).isEqualTo(Instant.parse("2026-08-20T01:10:00Z"));
            assertThat(item.durationMs()).isEqualTo(600_000L);
        });
        assertThat(result.historicalRecovery().scope()).isEqualTo("CURRENT_TARGET_MONTH_STATE");
        assertThat(result.historicalRecovery().statusCounts()).containsEntry("COMPLETED", 12L);
        assertThat(result.historicalRecovery().sourceCandleRowCount()).isEqualTo(1000);
        verifyNoInteractions(dailyExecutionQueryService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"failedTaskCount", "sourceIncompleteTaskCount"})
    void incompleteRecoveryExplainsWarningsInBothExecutionAndAffectedStep(String metric) throws Exception {
        when(repository.findExecution(11L)).thenReturn(java.util.Optional.of(
            execution(11L, "runHistoricalMonthRecoveryJob", "COMPLETED")
        ));
        when(repository.findParameters(List.of(11L))).thenReturn(Map.of());
        when(repository.findSteps(List.of(11L))).thenReturn(Map.of(11L, List.of(
            step(110L, 11L, "prepareStep", "COMPLETED", Map.of()),
            step(111L, 11L, "runHistoricalMonthRecoveryStep", "COMPLETED", Map.of(metric, 1))
        )));

        JobExecutionDetail result = service.execution(11L);

        assertThat(result.execution().status()).isEqualTo("COMPLETED");
        assertThat(result.execution().exitCode()).isEqualTo("COMPLETED");
        assertThat(result.execution().effectiveStatus()).isEqualTo("COMPLETED_WITH_WARNINGS");
        assertThat(result.execution().exitMessage())
            .isEqualTo("실행은 종료되었으나 실패하거나 미완료된 작업이 있습니다.");
        assertThat(result.steps()).extracting(item -> item.exitMessage())
            .containsExactly("성공하였습니다.", result.execution().exitMessage());
    }

    @Test
    void unreadableStepContextIsExposedWithoutHidingTheExecution() {
        ExecutionRow execution = execution(9L, "ingestPendingKlineJob", "COMPLETED");
        StepRow step = step(90L, 9L, "ingestPendingKlineStep", "COMPLETED", "not-serialized-context");
        when(repository.findExecution(9L)).thenReturn(java.util.Optional.of(execution));
        when(repository.findParameters(List.of(9L))).thenReturn(Map.of());
        when(repository.findSteps(List.of(9L))).thenReturn(Map.of(9L, List.of(step)));

        JobExecutionDetail result = service.execution(9L);

        assertThat(result.execution()).satisfies(item -> {
            assertThat(item.metricsAvailable()).isFalse();
            assertThat(item.metricsErrorCode()).isEqualTo("EXECUTION_CONTEXT_UNREADABLE");
            assertThat(item.status()).isEqualTo("COMPLETED");
        });
        assertThat(result.steps()).singleElement().satisfies(item -> {
            assertThat(item.metricsAvailable()).isFalse();
            assertThat(item.metricsErrorCode()).isEqualTo("EXECUTION_CONTEXT_UNREADABLE");
            assertThat(item.metrics()).isEmpty();
        });
        verifyNoInteractions(dailyExecutionQueryService);
    }

    @Test
    void exitMessagesExposeOnlyTheConciseRootCause() {
        String rootMessage = "Named parameter statuses is missing " + "x".repeat(400);
        String exitMessage = """
            org.springframework.dao.InvalidDataAccessApiUsageException: Query execution failed
                at org.springframework.orm.jpa.EntityManagerFactoryUtils.convertJpaAccessExceptionIfPossible(EntityManagerFactoryUtils.java:461)
            Caused by: java.lang.IllegalStateException: %s
                at org.springframework.data.jpa.repository.query.QueryParameterSetterFactory.findParameterForBinding(QueryParameterSetterFactory.java:139)
            """.formatted(rootMessage);
        ExecutionRow execution = execution(
            10L,
            "ingestPendingKlineJob",
            "FAILED",
            "FAILED",
            exitMessage
        );
        StepRow step = stepWithExit(100L, 10L, "ingestPendingKlineStep", exitMessage);
        when(repository.findExecution(10L)).thenReturn(java.util.Optional.of(execution));
        when(repository.findParameters(List.of(10L))).thenReturn(Map.of());
        when(repository.findSteps(List.of(10L))).thenReturn(Map.of(10L, List.of(step)));

        JobExecutionDetail result = service.execution(10L);

        assertThat(result.execution().exitMessage())
            .startsWith("IllegalStateException: Named parameter statuses is missing")
            .hasSize(300)
            .endsWith("...")
            .doesNotContain("org.springframework", "\n", "at ");
        assertThat(result.steps()).singleElement().satisfies(item ->
            assertThat(item.exitMessage()).isEqualTo(result.execution().exitMessage())
        );
    }

    private ExecutionRow execution(long id, String jobName, String status) {
        return execution(id, jobName, status, "COMPLETED", "");
    }

    private ExecutionRow execution(
        long id,
        String jobName,
        String status,
        String exitCode,
        String exitMessage
    ) {
        return new ExecutionRow(
            id,
            jobName,
            status,
            LocalDateTime.of(2026, 8, 20, 1, 0),
            LocalDateTime.of(2026, 8, 20, 1, 0),
            LocalDateTime.of(2026, 8, 20, 1, 10),
            LocalDateTime.of(2026, 8, 20, 1, 10),
            exitCode,
            exitMessage
        );
    }

    private StepRow stepWithExit(long stepId, long executionId, String stepName, String exitMessage) {
        return new StepRow(
            stepId,
            executionId,
            stepName,
            "FAILED",
            LocalDateTime.of(2026, 8, 20, 1, 0),
            LocalDateTime.of(2026, 8, 20, 1, 10),
            LocalDateTime.of(2026, 8, 20, 1, 10),
            0,
            1,
            0,
            0,
            0,
            0,
            0,
            0,
            "FAILED",
            exitMessage,
            ""
        );
    }

    private StepRow step(
        long stepId,
        long executionId,
        String stepName,
        String status,
        Map<String, Object> context
    ) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new DefaultExecutionContextSerializer().serialize(context, output);
        return new StepRow(
            stepId,
            executionId,
            stepName,
            status,
            LocalDateTime.of(2026, 8, 20, 1, 0),
            LocalDateTime.of(2026, 8, 20, 1, 10),
            LocalDateTime.of(2026, 8, 20, 1, 10),
            1,
            0,
            0,
            0,
            0,
            0,
            0,
            0,
            "COMPLETED",
            "",
            output.toString(java.nio.charset.StandardCharsets.UTF_8)
        );
    }

    private StepRow step(
        long stepId,
        long executionId,
        String stepName,
        String status,
        String serializedContext
    ) {
        return new StepRow(
            stepId,
            executionId,
            stepName,
            status,
            LocalDateTime.of(2026, 8, 20, 1, 0),
            LocalDateTime.of(2026, 8, 20, 1, 10),
            LocalDateTime.of(2026, 8, 20, 1, 10),
            1,
            0,
            0,
            0,
            0,
            0,
            0,
            0,
            "COMPLETED",
            "",
            serializedContext
        );
    }
}
