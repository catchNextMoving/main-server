package wcwdfu.weasel.batch.binance.job;

import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "binance.ingestion.enabled", havingValue = "true")
public class BinanceKlineIngestionJobRunner implements ApplicationRunner {

    private final JobOperator jobOperator;
    private final Job binanceKlineIngestionJob;

    public BinanceKlineIngestionJobRunner(JobOperator jobOperator, Job binanceKlineIngestionJob) {
        this.jobOperator = jobOperator;
        this.binanceKlineIngestionJob = binanceKlineIngestionJob;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        JobParameters parameters = new JobParametersBuilder()
            .addLong("requestedAt", System.currentTimeMillis())
            .toJobParameters();
        jobOperator.start(binanceKlineIngestionJob, parameters);
    }
}
