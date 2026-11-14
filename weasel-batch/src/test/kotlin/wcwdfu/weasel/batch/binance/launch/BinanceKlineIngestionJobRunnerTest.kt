package wcwdfu.weasel.batch.binance.launch

import java.util.Optional

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.batch.core.BatchStatus
import org.springframework.batch.core.job.Job
import org.springframework.batch.core.job.JobExecution
import org.springframework.batch.core.job.parameters.JobParameters
import org.springframework.batch.core.job.parameters.JobParametersBuilder
import org.springframework.batch.core.launch.JobOperator
import org.springframework.boot.ApplicationArguments
import org.springframework.mock.env.MockEnvironment
import wcwdfu.weasel.batch.binance.infra.lock.BinanceBatchAdvisoryLocks
import wcwdfu.weasel.batch.binance.infra.lock.PostgresSessionAdvisoryLockManager
import wcwdfu.weasel.batch.binance.infra.lock.PostgresSessionAdvisoryLockManager.LockHandle
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest
import wcwdfu.weasel.batch.binance.recovery.job.ManualMonthlyRecoveryRequestFactory
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestPeriodType
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.*

class BinanceKlineIngestionJobRunnerTest {
    private val jobOperator: JobOperator = Mockito.mock<JobOperator>(JobOperator::class.java)
    private val job: Job = Mockito.mock<Job>(Job::class.java)
    private val parameterFactory: BinanceJobParameterFactory =
        Mockito.mock<BinanceJobParameterFactory>(BinanceJobParameterFactory::class.java)
    private val advisoryLockManager: PostgresSessionAdvisoryLockManager =
        Mockito.mock<PostgresSessionAdvisoryLockManager>(PostgresSessionAdvisoryLockManager::class.java)
    private val lockHandle: LockHandle = Mockito.mock<LockHandle>(LockHandle::class.java)
    private val monthlyRequestFactory: ManualMonthlyRecoveryRequestFactory =
        Mockito.mock<ManualMonthlyRecoveryRequestFactory>(ManualMonthlyRecoveryRequestFactory::class.java)
    private val manualRequestService: ManualBatchRequestService =
        Mockito.mock<ManualBatchRequestService>(ManualBatchRequestService::class.java)

    @Test
    @kotlin.Throws(Exception::class)
    fun completedJobShouldReturnSuccessfulProcessExitCode() {
        val environment = MockEnvironment().withProperty("job", "run-daily-pipeline")
        val parameters = JobParameters()
        val execution: JobExecution? = Mockito.mock<JobExecution>(JobExecution::class.java)
        org.mockito.kotlin.whenever(parameterFactory.build("run-daily-pipeline")).thenReturn(parameters)
        org.mockito.kotlin.whenever(jobOperator.start(job, parameters)).thenReturn(execution)
        org.mockito.kotlin.whenever(execution!!.getStatus()).thenReturn(BatchStatus.COMPLETED)
        val runner = runner(environment)

        runner.run(Mockito.mock<ApplicationArguments>(ApplicationArguments::class.java))

        Assertions.assertThat(runner.getExitCode()).isZero()
        Mockito.verify<JobOperator>(jobOperator).start(job, parameters)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun failedJobShouldReturnFailedProcessExitCode() {
        val environment = MockEnvironment().withProperty("job", "run-daily-pipeline")
        val parameters = JobParameters()
        val execution: JobExecution? = Mockito.mock<JobExecution>(JobExecution::class.java)
        org.mockito.kotlin.whenever(parameterFactory.build("run-daily-pipeline")).thenReturn(parameters)
        org.mockito.kotlin.whenever(jobOperator.start(job, parameters)).thenReturn(execution)
        org.mockito.kotlin.whenever(execution!!.getStatus()).thenReturn(BatchStatus.FAILED)
        val runner = runner(environment)

        runner.run(Mockito.mock<ApplicationArguments>(ApplicationArguments::class.java))

        Assertions.assertThat(runner.getExitCode()).isEqualTo(1)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun disabledBatchShouldExitSuccessfullyWithoutLaunchingAJob() {
        val runner = runner(MockEnvironment())

        runner.run(Mockito.mock<ApplicationArguments>(ApplicationArguments::class.java))

        Assertions.assertThat(runner.getExitCode()).isZero()
        Mockito.verify<JobOperator>(jobOperator, Mockito.never()).start(job, JobParameters())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun alreadyRunningDailyCoordinatorShouldExitSuccessfullyWithoutLaunchingAJob() {
        val environment = MockEnvironment().withProperty("job", "run-daily-pipeline")
        org.mockito.kotlin.whenever(parameterFactory.build("run-daily-pipeline")).thenReturn(JobParameters())
        org.mockito.kotlin.whenever(advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.DAILY_COORDINATOR))
            .thenReturn(Optional.empty<LockHandle>())
        val runner = runner(environment, false)

        runner.run(Mockito.mock<ApplicationArguments>(ApplicationArguments::class.java))

        Assertions.assertThat(runner.getExitCode()).isZero()
        Mockito.verify<JobOperator>(jobOperator, Mockito.never()).start(job, JobParameters())
    }

    @Test
    fun retiredStandaloneDailyPreparationJobsShouldBeRejected() {
        for (retiredJob in mutableListOf<String>("sync-symbols", "check-daily-source")) {
            val environment = MockEnvironment().withProperty("job", retiredJob)
            org.mockito.kotlin.whenever(parameterFactory.build(retiredJob)).thenReturn(JobParameters())
            val runner = runner(environment)

            Assertions.assertThatThrownBy(ThrowingCallable {
                runner.run(
                    Mockito.mock<ApplicationArguments>(
                        ApplicationArguments::class.java
                    )
                )
            })
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining("Unsupported Binance ingestion job: " + retiredJob)
        }
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun manualDailyJobShouldWaitForTheNextSystemdRestartWhenCoordinatorLockIsBusy() {
        val request: DailyMarketDataManualRequest = Mockito.mock<DailyMarketDataManualRequest>(
            DailyMarketDataManualRequest::class.java
        )
        org.mockito.kotlin.whenever(request.periodType).thenReturn(
            DailyMarketDataManualRequestPeriodType.DAILY
        )
        org.mockito.kotlin.whenever(manualRequestService.require(41L)).thenReturn(request)
        val environment = MockEnvironment()
            .withProperty("job", "run-manual-daily-pipeline")
            .withProperty("manual-request-id", "41")
        org.mockito.kotlin.whenever(parameterFactory.build("run-manual-daily-pipeline")).thenReturn(JobParameters())
        val runner = runner(environment, false)

        runner.run(Mockito.mock<ApplicationArguments>(ApplicationArguments::class.java))

        Assertions.assertThat(runner.getExitCode())
            .isEqualTo(BinanceKlineIngestionJobRunner.TEMPORARY_LOCK_CONTENTION_EXIT_CODE)
        Mockito.verify<ManualBatchRequestService>(manualRequestService).markWaitingForLock(41L)
        Mockito.verify<JobOperator>(jobOperator, Mockito.never()).start(job, JobParameters())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun existingHostCommandDispatchesMonthlyRequestWithPersistedScope() {
        val environment = monthlyEnvironment()
        org.mockito.kotlin.whenever(advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.HISTORICAL_MONTH_RECOVERY))
            .thenReturn(Optional.of<LockHandle>(lockHandle))
        val execution: JobExecution = Mockito.mock<JobExecution>(JobExecution::class.java)
        org.mockito.kotlin.whenever(execution.getStatus()).thenReturn(BatchStatus.COMPLETED)
        org.mockito.kotlin.whenever(
            jobOperator.start(
                org.mockito.kotlin.eq(job),
                org.mockito.kotlin.any<JobParameters>()
            )
        ).thenReturn(execution)
        val runner = runner(environment, false)

        runner.run(Mockito.mock<ApplicationArguments>(ApplicationArguments::class.java))

        val captor = org.mockito.kotlin.argumentCaptor<JobParameters>()
        Mockito.verify<JobOperator>(jobOperator).start(org.mockito.kotlin.eq(job), captor.capture())
        Assertions.assertThat(captor.lastValue.getString("manualRequestId")).isEqualTo("42")
        Assertions.assertThat(captor.lastValue.getString("targetMonth")).isEqualTo("2023-07")
        Assertions.assertThat(captor.lastValue.getString("marketTypes")).isEqualTo("SPOT")
        Assertions.assertThat(captor.lastValue.getString("symbols")).isEqualTo("BTCUSDT")
        Assertions.assertThat(captor.lastValue.getString("triggerType")).isEqualTo("MANUAL")
        Mockito.verify<BinanceJobParameterFactory>(parameterFactory).build("run-historical-month-recovery")
        Mockito.verify<PostgresSessionAdvisoryLockManager>(advisoryLockManager, Mockito.never())
            .tryAcquire(BinanceBatchAdvisoryLocks.DAILY_COORDINATOR)
        Assertions.assertThat(runner.getExitCode()).isZero()
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun monthlyLockContentionPersistsWaitingStateAndReturnsRestartCode() {
        val environment = monthlyEnvironment()
        org.mockito.kotlin.whenever(advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.HISTORICAL_MONTH_RECOVERY))
            .thenReturn(Optional.empty<LockHandle>())
        val runner = runner(environment, false)

        runner.run(Mockito.mock<ApplicationArguments>(ApplicationArguments::class.java))

        Mockito.verify<ManualBatchRequestService>(manualRequestService).markWaitingForLock(42L)
        Mockito.verify<JobOperator>(jobOperator, Mockito.never()).start(
            org.mockito.kotlin.any<Job>(),
            org.mockito.kotlin.any<JobParameters>()
        )
        Assertions.assertThat(runner.getExitCode()).isEqualTo(75)
    }

    private fun monthlyEnvironment(): MockEnvironment {
        val environment = MockEnvironment()
            .withProperty("job", "run-manual-daily-pipeline")
            .withProperty("manual-request-id", "42")
        val request = DailyMarketDataManualRequest.monthly(
            YearMonth.of(2023, 7), mutableListOf<String>("SPOT"), DailyMarketDataManualSymbolSelectionMode.EXPLICIT,
            mutableListOf<String>("BTCUSDT"), 1L, "admin@example.com", null, Instant.parse("2026-08-01T00:00:00Z")
        )
        org.mockito.kotlin.whenever(manualRequestService.require(42L)).thenReturn(request)
        org.mockito.kotlin.whenever(monthlyRequestFactory.monthlyRequest(42L)).thenReturn(
            HistoricalMonthRecoveryRequest.manual(
                request, environment, Clock.fixed(Instant.parse("2026-08-01T00:00:00Z"), ZoneOffset.UTC)
            )
        )
        org.mockito.kotlin.whenever(parameterFactory.build("run-historical-month-recovery")).thenReturn(
            JobParametersBuilder()
                .addString("targetMonth", "2020-01")
                .addString("marketTypes", "USD_M_FUTURES")
                .addString("symbols", "ETHUSDT")
                .addString("triggerType", "AUTOMATIC")
                .toJobParameters()
        )
        return environment
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun historicalMonthRecoveryShouldUseItsOwnCoordinatorLock() {
        val environment = MockEnvironment().withProperty("job", "run-historical-month-recovery")
        val parameters = JobParameters()
        val execution: JobExecution? = Mockito.mock<JobExecution>(JobExecution::class.java)
        org.mockito.kotlin.whenever(parameterFactory.build("run-historical-month-recovery")).thenReturn(parameters)
        org.mockito.kotlin.whenever(advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.HISTORICAL_MONTH_RECOVERY))
            .thenReturn(Optional.of<LockHandle>(lockHandle))
        org.mockito.kotlin.whenever(jobOperator.start(job, parameters)).thenReturn(execution)
        org.mockito.kotlin.whenever(execution!!.getStatus()).thenReturn(BatchStatus.COMPLETED)
        val runner = runner(environment)

        runner.run(Mockito.mock<ApplicationArguments>(ApplicationArguments::class.java))

        Assertions.assertThat(runner.getExitCode()).isZero()
        Mockito.verify<JobOperator>(jobOperator).start(job, parameters)
        Mockito.verify<PostgresSessionAdvisoryLockManager>(advisoryLockManager)
            .tryAcquire(BinanceBatchAdvisoryLocks.HISTORICAL_MONTH_RECOVERY)
    }

    private fun runner(environment: MockEnvironment, lockAvailable: Boolean = true): BinanceKlineIngestionJobRunner {
        org.mockito.kotlin.whenever(advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.DAILY_COORDINATOR))
            .thenReturn(
                if (lockAvailable) Optional.of<LockHandle>(lockHandle) else Optional.empty<LockHandle>()
            )
        return BinanceKlineIngestionJobRunner(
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
        )
    }
}
