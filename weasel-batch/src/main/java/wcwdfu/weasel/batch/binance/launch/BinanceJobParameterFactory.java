package wcwdfu.weasel.batch.binance.launch;

import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;
import wcwdfu.weasel.market.collection.observability.BinanceBatchOption;

@Component
@RequiredArgsConstructor
public class BinanceJobParameterFactory {

    private final Environment environment;

    public JobParameters build(String requestedJob) {
        JobParametersBuilder builder = new JobParametersBuilder()
            .addString(BinanceBatchObservationContract.REQUESTED_JOB_PARAMETER, requestedJob)
            .addString(BinanceBatchObservationContract.TRIGGER_TYPE_PARAMETER, triggerType(requestedJob))
            .addLong(BinanceBatchObservationContract.REQUESTED_AT_PARAMETER, System.currentTimeMillis());

        for (BinanceBatchOption option : BinanceBatchOption.values()) {
            addOptionalString(builder, option.parameterName(), BinanceJobProperties.get(environment, option.propertyName()));
        }
        return builder.toJobParameters();
    }

    private String triggerType(String requestedJob) {
        String configured = BinanceJobProperties.get(environment, "trigger-type");
        if (configured != null && !configured.isBlank()) {
            String normalized = configured.trim().toUpperCase(Locale.ROOT);
            if (!normalized.equals(BinanceBatchObservationContract.AUTOMATIC_TRIGGER_TYPE)
                && !normalized.equals(BinanceBatchObservationContract.MANUAL_TRIGGER_TYPE)) {
                throw new IllegalArgumentException("trigger-type must be AUTOMATIC or MANUAL.");
            }
            return normalized;
        }
        return isAutomaticDailyJob(requestedJob)
            ? BinanceBatchObservationContract.AUTOMATIC_TRIGGER_TYPE
            : BinanceBatchObservationContract.MANUAL_TRIGGER_TYPE;
    }

    private boolean isAutomaticDailyJob(String requestedJob) {
        return "run-daily-pipeline".equals(requestedJob)
            || BinanceBatchObservationContract.RUN_DAILY_PIPELINE_JOB.equals(requestedJob);
    }

    private void addOptionalString(JobParametersBuilder builder, String key, String value) {
        if (value != null && !value.isBlank()) {
            builder.addString(key, value.trim());
        }
    }
}
