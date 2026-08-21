package wcwdfu.weasel.admin.batch.service;

import java.util.Map;

final class AdminBatchJobCatalog {

    private static final Map<String, Descriptor> DESCRIPTORS = Map.ofEntries(
        entry("discoverMonthlyKlineJob", "MONTHLY_DISCOVERY", "INGESTION"),
        entry("ingestPendingKlineJob", "PENDING_INGESTION", "INGESTION"),
        entry("ingestSingleKlineFileJob", "SINGLE_FILE_INGESTION", "INGESTION"),
        entry("discoverAndIngestKlineJob", "DISCOVERY_AND_INGESTION", "INGESTION"),
        entry("ensureCandlePartitionsJob", "CANDLE_PARTITION_PREPARATION", "PROCESSING"),
        entry("aggregateKlineCandlesJob", "CANDLE_AGGREGATION", "PROCESSING"),
        entry("generateChartWindowFeaturesJob", "FEATURE_GENERATION", "PROCESSING"),
        entry("runDailyMarketDataPipelineJob", "DAILY_PIPELINE", "PIPELINE"),
        entry("runManualDailyMarketDataPipelineJob", "MANUAL_DAILY_PIPELINE", "PIPELINE"),
        entry("auditHistoricalBinanceDayJob", "HISTORICAL_DAY_AUDIT", "AUDIT"),
        entry("runHistoricalMonthRecoveryJob", "HISTORICAL_MONTH_RECOVERY", "RECOVERY")
    );

    private AdminBatchJobCatalog() {
    }

    static Descriptor descriptor(String jobName) {
        return DESCRIPTORS.getOrDefault(jobName, new Descriptor("OTHER", "OTHER"));
    }

    private static Map.Entry<String, Descriptor> entry(String jobName, String jobType, String category) {
        return Map.entry(jobName, new Descriptor(jobType, category));
    }

    record Descriptor(String jobType, String category) {
    }
}
