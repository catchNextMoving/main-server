package wcwdfu.weasel.batch.binance.job;

import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class BinanceJobParameterFactory {

    private final Environment environment;

    public JobParameters build(String requestedJob) {
        JobParametersBuilder builder = new JobParametersBuilder()
            .addString("requestedJob", requestedJob)
            .addString("triggerType", triggerType(requestedJob))
            .addLong("requestedAt", System.currentTimeMillis());

        for (BinanceJobOption option : BinanceJobOption.values()) {
            addOptionalString(builder, option.parameterName(), BinanceJobProperties.get(environment, option.propertyName()));
        }
        return builder.toJobParameters();
    }

    private String triggerType(String requestedJob) {
        String configured = BinanceJobProperties.get(environment, "trigger-type");
        if (configured != null && !configured.isBlank()) {
            String normalized = configured.trim().toUpperCase(Locale.ROOT);
            if (!normalized.equals("AUTOMATIC") && !normalized.equals("MANUAL")) {
                throw new IllegalArgumentException("trigger-type must be AUTOMATIC or MANUAL.");
            }
            return normalized;
        }
        return isAutomaticDailyJob(requestedJob) ? "AUTOMATIC" : "MANUAL";
    }

    private boolean isAutomaticDailyJob(String requestedJob) {
        return "run-daily-pipeline".equals(requestedJob)
            || BinanceKlineIngestionJobConfig.RUN_DAILY_PIPELINE_JOB_NAME.equals(requestedJob);
    }

    private void addOptionalString(JobParametersBuilder builder, String key, String value) {
        if (value != null && !value.isBlank()) {
            builder.addString(key, value.trim());
        }
    }
}
