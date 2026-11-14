package wcwdfu.weasel.tradingjournal.service

import java.util.UUID

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.Claim
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.ExecutionStoppedException
import java.time.Instant
import java.util.*
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer

@Component
class TradingJournalWorker(
    private val jobs: TradingJournalJobRepository,
    private val execution: TradingJournalExecution,
    private val sync: TradingJournalSyncService,
    @param:Qualifier("tradingJournalTaskExecutor") private val executor: TaskExecutor
) {
    private val busy = AtomicBoolean()
    private val owner: String? = UUID.randomUUID().toString()

    @Scheduled(fixedDelayString = "\${app.trading-journal.worker-poll-interval:1000}")
    fun dispatch() {
        if (execution.isDraining || !busy.compareAndSet(false, true)) return
        try {
            executor.execute(Runnable { this.work() })
        } catch (exception: RejectedExecutionException) {
            busy.set(false) // No DB job has been claimed yet.
        }
    }

    private fun work() {
        try {
            if (execution.isDraining) return
            execution.claimNext(owner)!!.ifPresent(Consumer { job: Claim ->
                try {
                    execution.inJob(job, Runnable { sync.run(job) })
                } catch (exception: ExecutionStoppedException) {
                    log.info("Trading journal execution returned or ownership lost. syncId={}", job.id)
                } catch (exception: RuntimeException) {
                    // Infrastructure failures preserve progress and retry instead of stranding RUNNING.
                    log.error(
                        "Trading journal worker interrupted. syncId={} exceptionType={}",
                        job.id, exception.javaClass.getName()
                    )
                    try { jobs.defer(job, Instant.now().plusSeconds(10)) } catch (deferFailure: RuntimeException) {
                        log.warn("Trading journal retry scheduling deferred to lease recovery. syncId={}", job.id)
                    }
                } finally {
                    jobs.release(job)
                }
            })
        } finally {
            busy.set(false)
        }
    }

    companion object { private val log: Logger = LoggerFactory.getLogger(TradingJournalWorker::class.java) }
}
