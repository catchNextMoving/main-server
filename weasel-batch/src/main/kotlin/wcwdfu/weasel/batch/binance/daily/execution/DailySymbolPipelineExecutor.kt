package wcwdfu.weasel.batch.binance.daily.execution

import kotlin.math.min
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit

import jakarta.annotation.PreDestroy
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger

@Component
class DailySymbolPipelineExecutor(environment: Environment) {
    private val workerCount: Int
    private val executor: ExecutorService

    init {
        this.workerCount = BinanceJobProperties.getInt(
            environment,
            "daily-symbol-worker-count",
            DEFAULT_WORKER_COUNT
        )
        require(!(workerCount < 1 || workerCount > MAX_WORKER_COUNT)) { "daily-symbol-worker-count must be between 1 and " + MAX_WORKER_COUNT + "." }
        this.executor = Executors.newFixedThreadPool(workerCount, threadFactory())
    }

    fun executeAll(tasks: MutableList<out Runnable>) {
        if (tasks.isEmpty()) return

        val nextTaskIndex = AtomicInteger()
        val activeWorkerCount: Int = min(workerCount, tasks.size)
        val workers: MutableList<Future<*>> = ArrayList<Future<*>>(activeWorkerCount)
        for (workerIndex in 0..<activeWorkerCount) {
            workers.add(executor.submit(Runnable { runTasks(tasks, nextTaskIndex) }))
        }
        waitFor(workers)
    }

    fun workerCount(): Int { return workerCount }

    private fun runTasks(tasks: MutableList<out Runnable>, nextTaskIndex: AtomicInteger) {
        while (true) {
            val taskIndex = nextTaskIndex.getAndIncrement()
            if (taskIndex >= tasks.size) return
            tasks.get(taskIndex).run()
        }
    }

    private fun threadFactory(): ThreadFactory {
        val threadNumber = AtomicInteger()
        return ThreadFactory { task: Runnable ->
            val thread = Thread(task)
            thread.setName("daily-symbol-pipeline-" + threadNumber.incrementAndGet())
            thread
        }
    }

    private fun waitFor(workers: MutableList<Future<*>>) {
        for (worker in workers) {
            try { worker.get() } catch (exception: InterruptedException) {
                cancel(workers)
                Thread.currentThread().interrupt()
                throw IllegalStateException("Interrupted while processing daily symbol pipelines.", exception)
            } catch (exception: ExecutionException) {
                cancel(workers)
                val cause = exception.cause
                if (cause is RuntimeException) throw cause
                throw IllegalStateException("Failed to process daily symbol pipelines.", cause)
            }
        }
    }

    private fun cancel(workers: MutableList<Future<*>>) {
        for (worker in workers) worker.cancel(true)
    }

    @PreDestroy
    fun shutdown() {
        executor.shutdown()
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) executor.shutdownNow()
        } catch (exception: InterruptedException) {
            executor.shutdownNow()
            Thread.currentThread().interrupt()
        }
    }

    companion object {
        const val DEFAULT_WORKER_COUNT: Int = 4
        const val MAX_WORKER_COUNT: Int = 64
    }
}
