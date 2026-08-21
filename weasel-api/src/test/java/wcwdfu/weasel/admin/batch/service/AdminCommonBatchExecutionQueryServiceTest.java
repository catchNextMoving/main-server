package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.repository.dao.DefaultExecutionContextSerializer;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionDetail;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionPage;
import wcwdfu.weasel.admin.batch.service.SpringBatchMetadataQueryRepository.ExecutionRow;
import wcwdfu.weasel.admin.batch.service.SpringBatchMetadataQueryRepository.ExecutionSlice;
import wcwdfu.weasel.admin.batch.service.SpringBatchMetadataQueryRepository.HistoricalRecoveryRow;
import wcwdfu.weasel.admin.batch.service.SpringBatchMetadataQueryRepository.HistoricalRecoveryTaskRow;
import wcwdfu.weasel.admin.batch.service.SpringBatchMetadataQueryRepository.HistoricalRecoveryTaskSlice;
import wcwdfu.weasel.admin.batch.service.SpringBatchMetadataQueryRepository.StepRow;

class AdminCommonBatchExecutionQueryServiceTest {

    private final SpringBatchMetadataQueryRepository repository = mock(SpringBatchMetadataQueryRepository.class);
    private final AdminBatchExecutionQueryService dailyExecutionQueryService =
        mock(AdminBatchExecutionQueryService.class);
    private final AdminCommonBatchExecutionQueryService service =
        new AdminCommonBatchExecutionQueryService(repository, dailyExecutionQueryService);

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
        when(repository.findHistoricalRecoverySnapshot(java.time.LocalDate.of(2018, 2, 1)))
            .thenReturn(java.util.Optional.of(new HistoricalRecoveryRow(
                12, 36, 36, 36, 0, 1000, 500, 200, 180, 20,
                OffsetDateTime.of(2018, 3, 1, 0, 0, 0, 0, ZoneOffset.UTC)
            )));
        when(repository.findHistoricalRecoveryStatusCounts(java.time.LocalDate.of(2018, 2, 1)))
            .thenReturn(Map.of("COMPLETED", 12L));

        JobExecutionDetail result = service.execution(8L);

        assertThat(result.steps()).singleElement().satisfies(item ->
            assertThat(item.metrics()).containsEntry("completedTaskCount", 12)
        );
        assertThat(result.historicalRecovery().scope()).isEqualTo("CURRENT_TARGET_MONTH_STATE");
        assertThat(result.historicalRecovery().statusCounts()).containsEntry("COMPLETED", 12L);
        assertThat(result.historicalRecovery().sourceCandleRowCount()).isEqualTo(1000);
    }

    @Test
    void historicalRecoveryTasksExposeSymbolFailureCauseWithServerSideFilters() {
        HistoricalRecoveryTaskRow task = new HistoricalRecoveryTaskRow(
            91L,
            java.time.LocalDate.of(2018, 2, 1),
            "SPOT",
            "BCCUSDT",
            "FAILED",
            3,
            3,
            2,
            1,
            100,
            50,
            20,
            18,
            2,
            2,
            null,
            null,
            null,
            null,
            null,
            OffsetDateTime.of(2018, 3, 1, 0, 0, 0, 0, ZoneOffset.UTC),
            "INGESTING",
            "source failed",
            OffsetDateTime.of(2018, 2, 1, 0, 0, 0, 0, ZoneOffset.UTC),
            OffsetDateTime.of(2018, 3, 1, 0, 0, 0, 0, ZoneOffset.UTC)
        );
        when(repository.findHistoricalRecoveryTasks(
            java.time.LocalDate.of(2018, 2, 1), "FAILED", "SPOT", "BCC", 0, 50
        )).thenReturn(new HistoricalRecoveryTaskSlice(List.of(task), 1));

        var result = service.historicalRecoveryTasks("2018-02", "failed", "spot", "bcc", 1, 50);

        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.taskId()).isEqualTo(91L);
            assertThat(item.symbol()).isEqualTo("BCCUSDT");
            assertThat(item.failureStage()).isEqualTo("INGESTING");
            assertThat(item.errorMessage()).isEqualTo("source failed");
        });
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
}
