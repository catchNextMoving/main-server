package wcwdfu.weasel.batch.binance.launch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.boot.ApplicationArguments;
import org.springframework.mock.env.MockEnvironment;
import wcwdfu.weasel.batch.binance.infra.lock.BinanceBatchAdvisoryLocks;
import wcwdfu.weasel.batch.binance.infra.lock.PostgresSessionAdvisoryLockManager;
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest;
import wcwdfu.weasel.batch.binance.recovery.job.ManualMonthlyRecoveryRequestFactory;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestPeriodType;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode;

class BinanceKlineIngestionJobRunnerTest {

    private final JobOperator jobOperator = mock(JobOperator.class);
    private final Job job = mock(Job.class);
    private final BinanceJobParameterFactory parameterFactory = mock(BinanceJobParameterFactory.class);
    private final PostgresSessionAdvisoryLockManager advisoryLockManager =
        mock(PostgresSessionAdvisoryLockManager.class);
    private final PostgresSessionAdvisoryLockManager.LockHandle lockHandle =
        mock(PostgresSessionAdvisoryLockManager.LockHandle.class);
    private final ManualMonthlyRecoveryRequestFactory monthlyRequestFactory = mock(ManualMonthlyRecoveryRequestFactory.class);
    private final ManualBatchRequestService manualRequestService = mock(ManualBatchRequestService.class);

    @Test
    void completedJobShouldReturnSuccessfulProcessExitCode() throws Exception {
        MockEnvironment environment = new MockEnvironment().withProperty("job", "run-daily-pipeline");
        JobParameters parameters = new JobParameters();
        JobExecution execution = mock(JobExecution.class);
        when(parameterFactory.build("run-daily-pipeline")).thenReturn(parameters);
        when(jobOperator.start(job, parameters)).thenReturn(execution);
        when(execution.getStatus()).thenReturn(BatchStatus.COMPLETED);
        BinanceKlineIngestionJobRunner runner = runner(environment);

        runner.run(mock(ApplicationArguments.class));

        assertThat(runner.getExitCode()).isZero();
        verify(jobOperator).start(job, parameters);
    }

    @Test
    void failedJobShouldReturnFailedProcessExitCode() throws Exception {
        MockEnvironment environment = new MockEnvironment().withProperty("job", "run-daily-pipeline");
        JobParameters parameters = new JobParameters();
        JobExecution execution = mock(JobExecution.class);
        when(parameterFactory.build("run-daily-pipeline")).thenReturn(parameters);
        when(jobOperator.start(job, parameters)).thenReturn(execution);
        when(execution.getStatus()).thenReturn(BatchStatus.FAILED);
        BinanceKlineIngestionJobRunner runner = runner(environment);

        runner.run(mock(ApplicationArguments.class));

        assertThat(runner.getExitCode()).isEqualTo(1);
    }

    @Test
    void disabledBatchShouldExitSuccessfullyWithoutLaunchingAJob() throws Exception {
        BinanceKlineIngestionJobRunner runner = runner(new MockEnvironment());

        runner.run(mock(ApplicationArguments.class));

        assertThat(runner.getExitCode()).isZero();
        verify(jobOperator, never()).start(job, new JobParameters());
    }

    @Test
    void alreadyRunningDailyCoordinatorShouldExitSuccessfullyWithoutLaunchingAJob() throws Exception {
        MockEnvironment environment = new MockEnvironment().withProperty("job", "run-daily-pipeline");
        when(parameterFactory.build("run-daily-pipeline")).thenReturn(new JobParameters());
        when(advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.DAILY_COORDINATOR))
            .thenReturn(Optional.empty());
        BinanceKlineIngestionJobRunner runner = runner(environment, false);

        runner.run(mock(ApplicationArguments.class));

        assertThat(runner.getExitCode()).isZero();
        verify(jobOperator, never()).start(job, new JobParameters());
    }

    @Test
    void retiredStandaloneDailyPreparationJobsShouldBeRejected() {
        for (String retiredJob : java.util.List.of("sync-symbols", "check-daily-source")) {
            MockEnvironment environment = new MockEnvironment().withProperty("job", retiredJob);
            when(parameterFactory.build(retiredJob)).thenReturn(new JobParameters());
            BinanceKlineIngestionJobRunner runner = runner(environment);

            assertThatThrownBy(() -> runner.run(mock(ApplicationArguments.class)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported Binance ingestion job: " + retiredJob);
        }
    }

    @Test
    void manualDailyJobShouldWaitForTheNextSystemdRestartWhenCoordinatorLockIsBusy() throws Exception {
        var request = mock(DailyMarketDataManualRequest.class);
        when(request.getPeriodType()).thenReturn(DailyMarketDataManualRequestPeriodType.DAILY);
        when(manualRequestService.require(41L)).thenReturn(request);
        MockEnvironment environment = new MockEnvironment()
            .withProperty("job", "run-manual-daily-pipeline")
            .withProperty("manual-request-id", "41");
        when(parameterFactory.build("run-manual-daily-pipeline")).thenReturn(new JobParameters());
        BinanceKlineIngestionJobRunner runner = runner(environment, false);

        runner.run(mock(ApplicationArguments.class));

        assertThat(runner.getExitCode())
            .isEqualTo(BinanceKlineIngestionJobRunner.TEMPORARY_LOCK_CONTENTION_EXIT_CODE);
        verify(manualRequestService).markWaitingForLock(41L);
        verify(jobOperator, never()).start(job, new JobParameters());
    }

    @Test
    void existingHostCommandDispatchesMonthlyRequestWithPersistedScope() throws Exception {
        MockEnvironment environment = monthlyEnvironment();
        when(advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.HISTORICAL_MONTH_RECOVERY))
            .thenReturn(Optional.of(lockHandle));
        JobExecution execution = mock(JobExecution.class);
        when(execution.getStatus()).thenReturn(BatchStatus.COMPLETED);
        when(jobOperator.start(eq(job), any(JobParameters.class))).thenReturn(execution);
        var runner = runner(environment, false);

        runner.run(mock(ApplicationArguments.class));

        var captor = ArgumentCaptor.forClass(JobParameters.class);
        verify(jobOperator).start(eq(job), captor.capture());
        assertThat(captor.getValue().getString("manualRequestId")).isEqualTo("42");
        assertThat(captor.getValue().getString("targetMonth")).isEqualTo("2023-07");
        assertThat(captor.getValue().getString("marketTypes")).isEqualTo("SPOT");
        assertThat(captor.getValue().getString("symbols")).isEqualTo("BTCUSDT");
        assertThat(captor.getValue().getString("triggerType")).isEqualTo("MANUAL");
        verify(parameterFactory).build("run-historical-month-recovery");
        verify(advisoryLockManager, never()).tryAcquire(BinanceBatchAdvisoryLocks.DAILY_COORDINATOR);
        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void monthlyLockContentionPersistsWaitingStateAndReturnsRestartCode() throws Exception {
        MockEnvironment environment = monthlyEnvironment();
        when(advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.HISTORICAL_MONTH_RECOVERY))
            .thenReturn(Optional.empty());
        var runner = runner(environment, false);

        runner.run(mock(ApplicationArguments.class));

        verify(manualRequestService).markWaitingForLock(42L);
        verify(jobOperator, never()).start(any(Job.class), any(JobParameters.class));
        assertThat(runner.getExitCode()).isEqualTo(75);
    }

    private MockEnvironment monthlyEnvironment() {
        var environment = new MockEnvironment()
            .withProperty("job", "run-manual-daily-pipeline")
            .withProperty("manual-request-id", "42");
        var request = DailyMarketDataManualRequest.monthly(
            YearMonth.of(2023, 7), List.of("SPOT"), DailyMarketDataManualSymbolSelectionMode.EXPLICIT,
            List.of("BTCUSDT"), 1L, "admin@example.com", null, Instant.parse("2026-08-01T00:00:00Z")
        );
        when(manualRequestService.require(42L)).thenReturn(request);
        when(monthlyRequestFactory.monthlyRequest(42L)).thenReturn(HistoricalMonthRecoveryRequest.manual(
            request, environment, Clock.fixed(Instant.parse("2026-08-01T00:00:00Z"), ZoneOffset.UTC)
        ));
        when(parameterFactory.build("run-historical-month-recovery")).thenReturn(new JobParametersBuilder()
            .addString("targetMonth", "2020-01")
            .addString("marketTypes", "USD_M_FUTURES")
            .addString("symbols", "ETHUSDT")
            .addString("triggerType", "AUTOMATIC")
            .toJobParameters());
        return environment;
    }

    @Test
    void historicalMonthRecoveryShouldUseItsOwnCoordinatorLock() throws Exception {
        MockEnvironment environment = new MockEnvironment().withProperty("job", "run-historical-month-recovery");
        JobParameters parameters = new JobParameters();
        JobExecution execution = mock(JobExecution.class);
        when(parameterFactory.build("run-historical-month-recovery")).thenReturn(parameters);
        when(advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.HISTORICAL_MONTH_RECOVERY))
            .thenReturn(Optional.of(lockHandle));
        when(jobOperator.start(job, parameters)).thenReturn(execution);
        when(execution.getStatus()).thenReturn(BatchStatus.COMPLETED);
        BinanceKlineIngestionJobRunner runner = runner(environment);

        runner.run(mock(ApplicationArguments.class));

        assertThat(runner.getExitCode()).isZero();
        verify(jobOperator).start(job, parameters);
        verify(advisoryLockManager).tryAcquire(BinanceBatchAdvisoryLocks.HISTORICAL_MONTH_RECOVERY);
    }

    private BinanceKlineIngestionJobRunner runner(MockEnvironment environment) {
        return runner(environment, true);
    }

    private BinanceKlineIngestionJobRunner runner(MockEnvironment environment, boolean lockAvailable) {
        when(advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.DAILY_COORDINATOR)).thenReturn(
            lockAvailable ? Optional.of(lockHandle) : Optional.empty()
        );
        return new BinanceKlineIngestionJobRunner(
            jobOperator,
            job,
            job,
            job,
            job,
            job,
            job,
            job,
            job,
            job,
            job,
            job,
            environment,
            parameterFactory,
            advisoryLockManager,
            manualRequestService,
            monthlyRequestFactory
        );
    }
}
