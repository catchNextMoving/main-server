package wcwdfu.weasel.admin.batch.service

import wcwdfu.weasel.admin.batch.service.HistoricalRecoveryAdminQueryRepository.HistoricalRecoveryRow
import wcwdfu.weasel.admin.batch.service.HistoricalRecoveryAdminQueryRepository.HistoricalRecoveryTaskRow
import wcwdfu.weasel.admin.batch.service.HistoricalRecoveryAdminQueryRepository.HistoricalRecoveryTaskSlice

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoverySnapshot
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoveryTaskSummary
import wcwdfu.weasel.admin.batch.service.HistoricalRecoveryAdminQueryRepository.*
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.*

class AdminHistoricalRecoveryQueryServiceTest {
    private val repository: HistoricalRecoveryAdminQueryRepository =
        Mockito.mock<HistoricalRecoveryAdminQueryRepository>(HistoricalRecoveryAdminQueryRepository::class.java)
    private val service = AdminHistoricalRecoveryQueryService(repository)

    @Test
    fun tasksExposeSymbolFailureCauseWithServerSideFilters() {
        val task = task()
        org.mockito.kotlin.whenever(
            repository.findTasks(
                LocalDate.of(2018, 2, 1),
                "FAILED",
                "SPOT",
                "BCC",
                0,
                50
            )
        )
            .thenReturn(HistoricalRecoveryTaskSlice(java.util.List.of<HistoricalRecoveryTaskRow>(task), 1))

        val result = service.tasks("2018-02", "failed", "spot", "bcc", 1, 50)

        Assertions.assertThat<HistoricalRecoveryTaskSummary?>(result.items).singleElement()
            .satisfies(ThrowingConsumer { item: HistoricalRecoveryTaskSummary ->
                Assertions.assertThat(item.taskId).isEqualTo(91L)
                Assertions.assertThat(item.symbol).isEqualTo("BCCUSDT")
                Assertions.assertThat(item.failureStage).isEqualTo("INGESTING")
                Assertions.assertThat(item.errorMessage).isEqualTo("source failed")
            })
    }

    @Test
    fun snapshotUsesCurrentTargetMonthStateOnlyForHistoricalRecoveryJob() {
        val targetMonth = LocalDate.of(2018, 2, 1)
        org.mockito.kotlin.whenever(repository.findSnapshot(targetMonth)).thenReturn(
            Optional.of<HistoricalRecoveryRow>(
                HistoricalRecoveryRow(
                    12, 36, 36, 36, 0, 1000, 500, 200, 180, 20,
                    OffsetDateTime.of(2018, 3, 1, 0, 0, 0, 0, ZoneOffset.UTC)
                )
            )
        )
        org.mockito.kotlin.whenever(repository.findStatusCounts(targetMonth))
            .thenReturn(java.util.Map.of<String, Long>("COMPLETED", 12L))

        val snapshot = service.snapshot(
            "runHistoricalMonthRecoveryJob",
            java.util.Map.of<String, String>("targetMonth", "2018-02")
        )

        Assertions.assertThat(snapshot!!.scope).isEqualTo("CURRENT_TARGET_MONTH_STATE")
        Assertions.assertThat<String?, Long?>(snapshot.statusCounts).containsEntry("COMPLETED", 12L)
        Assertions.assertThat(snapshot.sourceCandleRowCount).isEqualTo(1000)
        Assertions.assertThat<HistoricalRecoverySnapshot?>(
            service.snapshot(
                "ingestPendingKlineJob",
                java.util.Map.of<String, String>("targetMonth", "2018-02")
            )
        ).isNull()
    }

    private fun task(): HistoricalRecoveryTaskRow {
        return HistoricalRecoveryTaskRow(
            91L,
            LocalDate.of(2018, 2, 1),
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
        )
    }
}
