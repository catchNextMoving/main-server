package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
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
    void executionsExposeEveryJobWithSafeParametersAndWarningStatus() throws Exception {
        ExecutionRow execution = execution(7L, "runHistoricalMonthRecoveryJob", "COMPLETED");
        StepRow step = step(70L, 7L, "runHistoricalMonthRecoveryStep", "COMPLETED", Map.of(
            "failedTaskCount", 2,
            "completedTaskCount", 8,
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

        assertThat(result.steps()).singleElement().satisfies(item ->
            assertThat(item.metrics()).containsEntry("completedTaskCount", 12)
        );
        assertThat(result.historicalRecovery().scope()).isEqualTo("CURRENT_TARGET_MONTH_STATE");
        assertThat(result.historicalRecovery().statusCounts()).containsEntry("COMPLETED", 12L);
        assertThat(result.historicalRecovery().sourceCandleRowCount()).isEqualTo(1000);
        verifyNoInteractions(dailyExecutionQueryService);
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

    private ExecutionRow execution(long id, String jobName, String status) {
        return new ExecutionRow(
            id,
            jobName,
            status,
            LocalDateTime.of(2026, 8, 20, 1, 0),
            LocalDateTime.of(2026, 8, 20, 1, 0),
            LocalDateTime.of(2026, 8, 20, 1, 10),
            LocalDateTime.of(2026, 8, 20, 1, 10),
            "COMPLETED",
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
