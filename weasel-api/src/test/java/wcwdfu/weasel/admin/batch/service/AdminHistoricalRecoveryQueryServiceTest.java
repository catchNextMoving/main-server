package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.admin.batch.service.HistoricalRecoveryAdminQueryRepository.HistoricalRecoveryRow;
import wcwdfu.weasel.admin.batch.service.HistoricalRecoveryAdminQueryRepository.HistoricalRecoveryTaskRow;
import wcwdfu.weasel.admin.batch.service.HistoricalRecoveryAdminQueryRepository.HistoricalRecoveryTaskSlice;

class AdminHistoricalRecoveryQueryServiceTest {

    private final HistoricalRecoveryAdminQueryRepository repository =
        mock(HistoricalRecoveryAdminQueryRepository.class);
    private final AdminHistoricalRecoveryQueryService service = new AdminHistoricalRecoveryQueryService(repository);

    @Test
    void tasksExposeSymbolFailureCauseWithServerSideFilters() {
        HistoricalRecoveryTaskRow task = task();
        when(repository.findTasks(LocalDate.of(2018, 2, 1), "FAILED", "SPOT", "BCC", 0, 50))
            .thenReturn(new HistoricalRecoveryTaskSlice(List.of(task), 1));

        var result = service.tasks("2018-02", "failed", "spot", "bcc", 1, 50);

        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.taskId()).isEqualTo(91L);
            assertThat(item.symbol()).isEqualTo("BCCUSDT");
            assertThat(item.failureStage()).isEqualTo("INGESTING");
            assertThat(item.errorMessage()).isEqualTo("source failed");
        });
    }

    @Test
    void snapshotUsesCurrentTargetMonthStateOnlyForHistoricalRecoveryJob() {
        LocalDate targetMonth = LocalDate.of(2018, 2, 1);
        when(repository.findSnapshot(targetMonth)).thenReturn(java.util.Optional.of(new HistoricalRecoveryRow(
            12, 36, 36, 36, 0, 1000, 500, 200, 180, 20,
            OffsetDateTime.of(2018, 3, 1, 0, 0, 0, 0, ZoneOffset.UTC)
        )));
        when(repository.findStatusCounts(targetMonth)).thenReturn(Map.of("COMPLETED", 12L));

        var snapshot = service.snapshot(
            "runHistoricalMonthRecoveryJob",
            Map.of("targetMonth", "2018-02")
        );

        assertThat(snapshot.scope()).isEqualTo("CURRENT_TARGET_MONTH_STATE");
        assertThat(snapshot.statusCounts()).containsEntry("COMPLETED", 12L);
        assertThat(snapshot.sourceCandleRowCount()).isEqualTo(1000);
        assertThat(service.snapshot("ingestPendingKlineJob", Map.of("targetMonth", "2018-02"))).isNull();
    }

    private HistoricalRecoveryTaskRow task() {
        return new HistoricalRecoveryTaskRow(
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
        );
    }
}
