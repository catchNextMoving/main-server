package wcwdfu.weasel.batch.binance.daily.execution;

import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;

@Component
public class DailySymbolPipelineExecutor {

    static final int DEFAULT_WORKER_COUNT = 4;
    static final int MAX_WORKER_COUNT = 64;

    private final int workerCount;
    private final ExecutorService executor;

    public DailySymbolPipelineExecutor(Environment environment) {
        this.workerCount = BinanceJobProperties.getInt(
            environment,
            "daily-symbol-worker-count",
            DEFAULT_WORKER_COUNT
        );
        if (workerCount < 1 || workerCount > MAX_WORKER_COUNT) {
            throw new IllegalArgumentException(
                "daily-symbol-worker-count must be between 1 and " + MAX_WORKER_COUNT + "."
            );
        }
        this.executor = Executors.newFixedThreadPool(workerCount, threadFactory());
    }

    public void executeAll(List<? extends Runnable> tasks) {
        if (tasks.isEmpty()) {
            return;
        }

        AtomicInteger nextTaskIndex = new AtomicInteger();
        int activeWorkerCount = Math.min(workerCount, tasks.size());
        List<Future<?>> workers = new ArrayList<>(activeWorkerCount);
        for (int workerIndex = 0; workerIndex < activeWorkerCount; workerIndex++) {
            workers.add(executor.submit(() -> runTasks(tasks, nextTaskIndex)));
        }
        waitFor(workers);
    }

    int workerCount() {
        return workerCount;
    }

    private void runTasks(List<? extends Runnable> tasks, AtomicInteger nextTaskIndex) {
        while (true) {
            int taskIndex = nextTaskIndex.getAndIncrement();
            if (taskIndex >= tasks.size()) {
                return;
            }
            tasks.get(taskIndex).run();
        }
    }

    private ThreadFactory threadFactory() {
        AtomicInteger threadNumber = new AtomicInteger();
        return task -> {
            Thread thread = new Thread(task);
            thread.setName("daily-symbol-pipeline-" + threadNumber.incrementAndGet());
            return thread;
        };
    }

    private void waitFor(List<Future<?>> workers) {
        for (Future<?> worker : workers) {
            try {
                worker.get();
            } catch (InterruptedException exception) {
                cancel(workers);
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while processing daily symbol pipelines.", exception);
            } catch (ExecutionException exception) {
                cancel(workers);
                Throwable cause = exception.getCause();
                if (cause instanceof RuntimeException runtimeException) {
                    throw runtimeException;
                }
                throw new IllegalStateException("Failed to process daily symbol pipelines.", cause);
            }
        }
    }

    private void cancel(List<Future<?>> workers) {
        for (Future<?> worker : workers) {
            worker.cancel(true);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException exception) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
