package wcwdfu.weasel.admin.batch.service

import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoverySnapshot
import wcwdfu.weasel.admin.batch.service.SpringBatchExecutionQueryRepository.ExecutionRow
import wcwdfu.weasel.admin.batch.service.SpringBatchExecutionQueryRepository.ExecutionSlice
import wcwdfu.weasel.admin.batch.service.SpringBatchExecutionQueryRepository.StepRow

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.assertj.core.api.iterable.ThrowingExtractor
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito
import org.springframework.batch.core.repository.dao.DefaultExecutionContextSerializer
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.*
import wcwdfu.weasel.admin.batch.service.SpringBatchExecutionQueryRepository.*
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.*

class AdminCommonBatchExecutionQueryServiceTest {
    private val repository: SpringBatchExecutionQueryRepository =
        Mockito.mock<SpringBatchExecutionQueryRepository>(SpringBatchExecutionQueryRepository::class.java)
    private val dailyExecutionQueryService: AdminBatchExecutionQueryService? =
        Mockito.mock<AdminBatchExecutionQueryService>(AdminBatchExecutionQueryService::class.java)
    private val historicalRecoveryQueryService: AdminHistoricalRecoveryQueryService =
        Mockito.mock<AdminHistoricalRecoveryQueryService>(AdminHistoricalRecoveryQueryService::class.java)
    private val service = AdminCommonBatchExecutionQueryService(
        repository,
        dailyExecutionQueryService!!,
        historicalRecoveryQueryService,
        BatchExecutionContextMetricReader()
    )

    @Test
    fun currentExecutionsOmitNullPublicParameterValues() {
        org.mockito.kotlin.whenever(repository.findActiveExecutions())
            .thenReturn(mutableListOf(execution(7L, "runHistoricalMonthRecoveryJob", "STARTED")))
        org.mockito.kotlin.whenever(repository.findParameters(mutableListOf(7L)))
            .thenReturn(mapOf(7L to mapOf("targetMonth" to null, "triggerType" to "MANUAL")))

        val result = service.currentExecutions()

        Assertions.assertThat(result.items!![0].parameters)
            .containsEntry("triggerType", "MANUAL").doesNotContainKey("targetMonth")
    }
    @Test
    fun executionsConvertKoreanDateToUtcRangeAndPreserveUtcTimestamps() {
        val startedAt = LocalDateTime.of(2026, 9, 5, 11, 0)
        val execution = ExecutionRow(
            58L, "runDailyMarketDataPipelineJob", "COMPLETED",
            startedAt.minusSeconds(1), startedAt, startedAt.plusSeconds(97), startedAt.plusSeconds(98),
            "COMPLETED", ""
        )
        org.mockito.kotlin.whenever(
            repository.findExecutions(
                LocalDateTime.of(2026, 9, 4, 15, 0), LocalDateTime.of(2026, 9, 5, 15, 0),
                null, null, 0, 20
            )
        ).thenReturn(ExecutionSlice(java.util.List.of<ExecutionRow>(execution), 1))

        val result = service.executions(LocalDate.of(2026, 9, 5), null, null, 1, 20)

        Assertions.assertThat<JobExecutionSummary?>(result.items).singleElement()
            .satisfies(ThrowingConsumer { item: JobExecutionSummary ->
                Assertions.assertThat(item.createdAt).isEqualTo(Instant.parse("2026-09-05T10:59:59Z"))
                Assertions.assertThat(item.startedAt).isEqualTo(Instant.parse("2026-09-05T11:00:00Z"))
                Assertions.assertThat(item.completedAt).isEqualTo(Instant.parse("2026-09-05T11:01:37Z"))
                Assertions.assertThat(item.lastUpdatedAt).isEqualTo(Instant.parse("2026-09-05T11:01:38Z"))
                Assertions.assertThat(item.durationMs).isEqualTo(97000L)
            })
    }

    @Test
    fun currentExecutionsPreserveUtcStartAndMissingCompletion() {
        val startedAt = LocalDateTime.of(2026, 9, 4, 15, 0)
        org.mockito.kotlin.whenever(repository.findActiveExecutions()).thenReturn(
            java.util.List.of<ExecutionRow>(
                ExecutionRow(
                    53L, "runDailyMarketDataPipelineJob", "STARTED",
                    startedAt, startedAt, null, null, "UNKNOWN", ""
                )
            )
        )

        Assertions.assertThat<JobExecutionSummary?>(service.currentExecutions().items).singleElement().satisfies(
            ThrowingConsumer { item: JobExecutionSummary ->
                Assertions.assertThat(item.startedAt).isEqualTo(Instant.parse("2026-09-04T15:00:00Z"))
                Assertions.assertThat(item.completedAt).isNull()
                Assertions.assertThat(item.lastUpdatedAt).isNull()
                Assertions.assertThat(item.durationMs).isNull()
            })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun executionsExposeEveryJobWithSafeParametersAndWarningStatus() {
        val execution = execution(7L, "runHistoricalMonthRecoveryJob", "COMPLETED")
        val step = step(
            70L, 7L, "runHistoricalMonthRecoveryStep", "COMPLETED", java.util.Map.of<String, Any?>(
                "failedTaskCount", 2,
                "completedTaskCount", 8,
                "pendingSymbolCount", 17,
                "unpublishedInternalValue", 99
            )
        )
        org.mockito.kotlin.whenever(repository.findExecutions(null, null, null, null, 0, 20))
            .thenReturn(ExecutionSlice(java.util.List.of<ExecutionRow>(execution), 1))
        org.mockito.kotlin.whenever(
            repository.findParameters(
                mutableListOf<Long>(
                    7L
                )
            )
        ).thenReturn(
            java.util.Map.of<Long?, MutableMap<String, String>?>(
                7L, java.util.Map.of<String, String>(
                    "targetMonth", "2018-01",
                    "triggerType", "MANUAL",
                    "secret", "must-not-be-exposed"
                )
            )
        )
        org.mockito.kotlin.whenever(repository.findSteps(mutableListOf<Long>(7L)))
            .thenReturn(
                java.util.Map.of<Long?, MutableList<StepRow>?>(7L, java.util.List.of<StepRow>(step))
            )

        val result = service.executions(null, null, null, 1, 20)

        Assertions.assertThat<JobExecutionSummary?>(result.items).singleElement()
            .satisfies(ThrowingConsumer { item: JobExecutionSummary ->
                Assertions.assertThat(item.jobType).isEqualTo("HISTORICAL_MONTH_RECOVERY")
                Assertions.assertThat(item.category).isEqualTo("RECOVERY")
                Assertions.assertThat(item.effectiveStatus).isEqualTo("COMPLETED_WITH_WARNINGS")
                Assertions.assertThat(item.exitMessage).isEqualTo("실행은 종료되었으나 실패하거나 미완료된 작업이 있습니다.")
                Assertions.assertThat<String?, Number?>(item.metrics).containsEntry("failedTaskCount", 2L)
                    .containsEntry("completedTaskCount", 8L)
                    .containsEntry("pendingSymbolCount", 17L)
                    .doesNotContainKey("unpublishedInternalValue")
                Assertions.assertThat<String?, String?>(item.parameters).containsEntry("targetMonth", "2018-01")
                    .doesNotContainKey("secret")
            })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun executionDetailIncludesWhitelistedMetricsAndCurrentHistoricalMonthSnapshot() {
        val execution = execution(8L, "runHistoricalMonthRecoveryJob", "COMPLETED")
        val step = step(
            80L, 8L, "runHistoricalMonthRecoveryStep", "COMPLETED", java.util.Map.of<String, Any?>(
                "completedTaskCount", 12,
                "failedTaskCount", 0
            )
        )
        org.mockito.kotlin.whenever(repository.findExecution(8L))
            .thenReturn(Optional.of<ExecutionRow>(execution))
        org.mockito.kotlin.whenever(
            repository.findParameters(
                mutableListOf<Long>(
                    8L
                )
            )
        ).thenReturn(
            java.util.Map.of<Long?, MutableMap<String, String>?>(
                8L, java.util.Map.of<String, String>(
                    "targetMonth", "2018-02",
                    "triggerType", "MANUAL"
                )
            )
        )
        org.mockito.kotlin.whenever(repository.findSteps(mutableListOf<Long>(8L)))
            .thenReturn(
                java.util.Map.of<Long?, MutableList<StepRow>?>(8L, java.util.List.of<StepRow>(step))
            )
        val snapshot = HistoricalRecoverySnapshot(
            "CURRENT_TARGET_MONTH_STATE", "2018-02", 12, java.util.Map.of<String, Long>("COMPLETED", 12L),
            36, 36, 36, 0, 1000, 500, 200, 180, 20,
            Instant.parse("2018-03-01T00:00:00Z")
        )
        org.mockito.kotlin.whenever(
            historicalRecoveryQueryService.snapshot(
                "runHistoricalMonthRecoveryJob", java.util.Map.of<String, String>(
                    "targetMonth", "2018-02",
                    "triggerType", "MANUAL"
                )
            )
        ).thenReturn(snapshot)

        val result = service.execution(8L)

        Assertions.assertThat(result.execution!!.effectiveStatus).isEqualTo("COMPLETED")
        Assertions.assertThat(result.execution.exitMessage).isEqualTo("성공하였습니다.")
        Assertions.assertThat(result.execution.startedAt).isEqualTo(Instant.parse("2026-08-20T01:00:00Z"))
        Assertions.assertThat<JobStepExecutionSummary?>(result.steps).singleElement()
            .satisfies(ThrowingConsumer { item: JobStepExecutionSummary ->
                Assertions.assertThat(item.exitMessage).isEqualTo("성공하였습니다.")
                Assertions.assertThat<String?, Any?>(item.metrics).containsEntry("completedTaskCount", 12)
                Assertions.assertThat(item.startedAt).isEqualTo(Instant.parse("2026-08-20T01:00:00Z"))
                Assertions.assertThat(item.completedAt).isEqualTo(Instant.parse("2026-08-20T01:10:00Z"))
                Assertions.assertThat(item.lastUpdatedAt).isEqualTo(Instant.parse("2026-08-20T01:10:00Z"))
                Assertions.assertThat(item.durationMs).isEqualTo(600000L)
            })
        Assertions.assertThat(result.historicalRecovery!!.scope).isEqualTo("CURRENT_TARGET_MONTH_STATE")
        Assertions.assertThat<String?, Long?>(result.historicalRecovery.statusCounts).containsEntry("COMPLETED", 12L)
        Assertions.assertThat(result.historicalRecovery.sourceCandleRowCount).isEqualTo(1000)
        Mockito.verifyNoInteractions(dailyExecutionQueryService)
    }

    @ParameterizedTest
    @ValueSource(strings = ["failedTaskCount", "sourceIncompleteTaskCount"])
    @kotlin.Throws(Exception::class)
    fun incompleteRecoveryExplainsWarningsInBothExecutionAndAffectedStep(metric: String) {
        org.mockito.kotlin.whenever(repository.findExecution(11L)).thenReturn(
            Optional.of<ExecutionRow>(
                execution(11L, "runHistoricalMonthRecoveryJob", "COMPLETED")
            )
        )
        org.mockito.kotlin.whenever(
            repository.findParameters(
                mutableListOf<Long>(
                    11L
                )
            )
        ).thenReturn(
            java.util.Map.of<Long?, MutableMap<String, String>?>()
        )
        org.mockito.kotlin.whenever(repository.findSteps(mutableListOf<Long>(11L)))
            .thenReturn(
                java.util.Map.of<Long?, MutableList<StepRow>?>(
                    11L, java.util.List.of<StepRow>(
                        step(110L, 11L, "prepareStep", "COMPLETED", java.util.Map.of<String, Any?>()),
                        step(111L, 11L, "runHistoricalMonthRecoveryStep", "COMPLETED", java.util.Map.of<String, Any?>(metric, 1))
                    )
                )
            )

        val result = service.execution(11L)

        Assertions.assertThat(result.execution!!.status).isEqualTo("COMPLETED")
        Assertions.assertThat(result.execution.exitCode).isEqualTo("COMPLETED")
        Assertions.assertThat(result.execution.effectiveStatus).isEqualTo("COMPLETED_WITH_WARNINGS")
        Assertions.assertThat(result.execution.exitMessage)
            .isEqualTo("실행은 종료되었으나 실패하거나 미완료된 작업이 있습니다.")
        Assertions.assertThat<JobStepExecutionSummary?>(result.steps)
            .extracting<String?, RuntimeException?>(ThrowingExtractor { item: JobStepExecutionSummary -> item.exitMessage })
            .containsExactly("성공하였습니다.", result.execution.exitMessage)
    }

    @Test
    fun unreadableStepContextIsExposedWithoutHidingTheExecution() {
        val execution = execution(9L, "ingestPendingKlineJob", "COMPLETED")
        val step = step(90L, 9L, "ingestPendingKlineStep", "COMPLETED", "not-serialized-context")
        org.mockito.kotlin.whenever(repository.findExecution(9L))
            .thenReturn(Optional.of<ExecutionRow>(execution))
        org.mockito.kotlin.whenever(
            repository.findParameters(
                mutableListOf<Long>(
                    9L
                )
            )
        ).thenReturn(
            java.util.Map.of<Long?, MutableMap<String, String>?>()
        )
        org.mockito.kotlin.whenever(repository.findSteps(mutableListOf<Long>(9L)))
            .thenReturn(
                java.util.Map.of<Long?, MutableList<StepRow>?>(9L, java.util.List.of<StepRow>(step))
            )

        val result = service.execution(9L)

        Assertions.assertThat<JobExecutionSummary?>(result.execution)
            .satisfies(ThrowingConsumer { item: JobExecutionSummary ->
                Assertions.assertThat(item.metricsAvailable).isFalse()
                Assertions.assertThat(item.metricsErrorCode).isEqualTo("EXECUTION_CONTEXT_UNREADABLE")
                Assertions.assertThat(item.status).isEqualTo("COMPLETED")
            })
        Assertions.assertThat<JobStepExecutionSummary?>(result.steps).singleElement()
            .satisfies(ThrowingConsumer { item: JobStepExecutionSummary ->
                Assertions.assertThat(item.metricsAvailable).isFalse()
                Assertions.assertThat(item.metricsErrorCode).isEqualTo("EXECUTION_CONTEXT_UNREADABLE")
                Assertions.assertThat<String?, Any?>(item.metrics).isEmpty()
            })
        Mockito.verifyNoInteractions(dailyExecutionQueryService)
    }

    @Test
    fun exitMessagesExposeOnlyTheConciseRootCause() {
        val rootMessage = "Named parameter statuses is missing " + "x".repeat(400)
        val exitMessage: String? = """org.springframework.dao.InvalidDataAccessApiUsageException: Query execution failed
    at org.springframework.orm.jpa.EntityManagerFactoryUtils.convertJpaAccessExceptionIfPossible(EntityManagerFactoryUtils.java:461)
Caused by: java.lang.IllegalStateException: %s
    at org.springframework.data.jpa.repository.query.QueryParameterSetterFactory.findParameterForBinding(QueryParameterSetterFactory.java:139)""".format(rootMessage)
        val execution = execution(
            10L,
            "ingestPendingKlineJob",
            "FAILED",
            "FAILED",
            exitMessage
        )
        val step = stepWithExit(100L, 10L, "ingestPendingKlineStep", exitMessage)
        org.mockito.kotlin.whenever(repository.findExecution(10L))
            .thenReturn(Optional.of<ExecutionRow>(execution))
        org.mockito.kotlin.whenever(
            repository.findParameters(
                mutableListOf<Long>(
                    10L
                )
            )
        ).thenReturn(
            java.util.Map.of<Long?, MutableMap<String, String>?>()
        )
        org.mockito.kotlin.whenever(repository.findSteps(mutableListOf<Long>(10L)))
            .thenReturn(
                java.util.Map.of<Long?, MutableList<StepRow>?>(10L, java.util.List.of<StepRow>(step))
            )

        val result = service.execution(10L)

        Assertions.assertThat(result.execution!!.exitMessage)
            .startsWith("IllegalStateException: Named parameter statuses is missing")
            .hasSize(300)
            .endsWith("...")
            .doesNotContain("org.springframework", "\n", "at ")
        Assertions.assertThat<JobStepExecutionSummary?>(result.steps).singleElement()
            .satisfies(ThrowingConsumer { item: JobStepExecutionSummary ->
                Assertions.assertThat(item.exitMessage).isEqualTo(result.execution.exitMessage)
            }
            )
    }

    private fun execution(
        id: Long,
        jobName: String?,
        status: String?,
        exitCode: String? = "COMPLETED",
        exitMessage: String? = ""
    ): ExecutionRow {
        return ExecutionRow(
            id,
            jobName,
            status,
            LocalDateTime.of(2026, 8, 20, 1, 0),
            LocalDateTime.of(2026, 8, 20, 1, 0),
            LocalDateTime.of(2026, 8, 20, 1, 10),
            LocalDateTime.of(2026, 8, 20, 1, 10),
            exitCode,
            exitMessage
        )
    }

    private fun stepWithExit(stepId: Long, executionId: Long, stepName: String?, exitMessage: String?): StepRow {
        return StepRow(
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
        )
    }

    @kotlin.Throws(Exception::class)
    private fun step(
        stepId: Long,
        executionId: Long,
        stepName: String?,
        status: String?,
        context: MutableMap<String, Any?>
    ): StepRow {
        val output = ByteArrayOutputStream()
        DefaultExecutionContextSerializer().serialize(context.mapValues { requireNotNull(it.value) }, output)
        return StepRow(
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
            output.toString(StandardCharsets.UTF_8)
        )
    }

    private fun step(
        stepId: Long,
        executionId: Long,
        stepName: String?,
        status: String?,
        serializedContext: String?
    ): StepRow {
        return StepRow(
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
        )
    }
}
