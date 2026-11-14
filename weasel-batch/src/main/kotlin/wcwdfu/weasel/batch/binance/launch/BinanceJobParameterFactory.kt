package wcwdfu.weasel.batch.binance.launch

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.batch.core.job.parameters.JobParameters
import org.springframework.batch.core.job.parameters.JobParametersBuilder
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract
import wcwdfu.weasel.market.collection.observability.BinanceBatchOption

@Component
class BinanceJobParameterFactory(
    private val environment: Environment
) {

    fun build(requestedJob: String?): JobParameters? {
        val builder = JobParametersBuilder()
            .addString(BinanceBatchObservationContract.REQUESTED_JOB_PARAMETER, requestedJob)
            .addString(BinanceBatchObservationContract.TRIGGER_TYPE_PARAMETER, triggerType(requestedJob))
            .addLong(BinanceBatchObservationContract.REQUESTED_AT_PARAMETER, System.currentTimeMillis())

        for (option in BinanceBatchOption.entries) {
            addOptionalString(
                builder,
                option.parameterName(),
                BinanceJobProperties.get(environment, option.propertyName()!!)
            )
        }
        return builder.toJobParameters()
    }

    private fun triggerType(requestedJob: String?): String {
        val configured = BinanceJobProperties.get(environment, "trigger-type")
        if (configured != null && !configured.isJavaBlank()) {
            val normalized: String = configured.trim { it <= ' ' }.uppercase()
            require(!(normalized != BinanceBatchObservationContract.AUTOMATIC_TRIGGER_TYPE && normalized != BinanceBatchObservationContract.MANUAL_TRIGGER_TYPE)) { "trigger-type must be AUTOMATIC or MANUAL." }
            return normalized
        }
        return if (isAutomaticDailyJob(requestedJob))
            BinanceBatchObservationContract.AUTOMATIC_TRIGGER_TYPE
        else
            BinanceBatchObservationContract.MANUAL_TRIGGER_TYPE
    }

    private fun isAutomaticDailyJob(requestedJob: String?): Boolean {
        return "run-daily-pipeline" == requestedJob
                || BinanceBatchObservationContract.RUN_DAILY_PIPELINE_JOB == requestedJob
    }

    private fun addOptionalString(builder: JobParametersBuilder, key: String?, value: String?) {
        if (value != null && !value.isJavaBlank()) {
            builder.addString(key, value.trim { it <= ' ' })
        }
    }
}
