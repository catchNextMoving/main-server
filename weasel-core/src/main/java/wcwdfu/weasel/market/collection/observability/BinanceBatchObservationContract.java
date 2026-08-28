package wcwdfu.weasel.market.collection.observability;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public final class BinanceBatchObservationContract {

    public static final String REQUESTED_JOB_PARAMETER = "requestedJob";
    public static final String REQUESTED_AT_PARAMETER = "requestedAt";
    public static final String TRIGGER_TYPE_PARAMETER = "triggerType";
    public static final String MANUAL_REQUEST_ID = BinanceBatchOption.MANUAL_REQUEST_ID.parameterName();
    public static final String TARGET_MONTH_PARAMETER = BinanceBatchOption.TARGET_MONTH.parameterName();
    public static final String AUTOMATIC_TRIGGER_TYPE = "AUTOMATIC";
    public static final String MANUAL_TRIGGER_TYPE = "MANUAL";
    public static final String METRICS_UNREADABLE_ERROR = "EXECUTION_CONTEXT_UNREADABLE";

    public static final String DISCOVER_MONTHLY_JOB = "discoverMonthlyKlineJob";
    public static final String INGEST_PENDING_JOB = "ingestPendingKlineJob";
    public static final String INGEST_SINGLE_JOB = "ingestSingleKlineFileJob";
    public static final String DISCOVER_AND_INGEST_JOB = "discoverAndIngestKlineJob";
    public static final String ENSURE_CANDLE_PARTITIONS_JOB = "ensureCandlePartitionsJob";
    public static final String AGGREGATE_CANDLES_JOB = "aggregateKlineCandlesJob";
    public static final String GENERATE_CHART_WINDOW_FEATURES_JOB = "generateChartWindowFeaturesJob";
    public static final String RUN_DAILY_PIPELINE_JOB = "runDailyMarketDataPipelineJob";
    public static final String RUN_MANUAL_DAILY_PIPELINE_JOB = "runManualDailyMarketDataPipelineJob";
    public static final String AUDIT_HISTORICAL_DAY_JOB = "auditHistoricalBinanceDayJob";
    public static final String RUN_HISTORICAL_MONTH_RECOVERY_JOB = "runHistoricalMonthRecoveryJob";

    public static final String SCANNED_FILE_COUNT = "scannedFileCount";
    public static final String CREATED_FILE_COUNT = "createdFileCount";
    public static final String EXISTING_FILE_COUNT = "existingFileCount";
    public static final String SELECTED_FILE_COUNT = "selectedFileCount";
    public static final String IMPORTED_FILE_COUNT = "importedFileCount";
    public static final String FAILED_FILE_COUNT = "failedFileCount";
    public static final String PARSED_ROW_COUNT = "parsedRowCount";
    public static final String SOURCE_CANDLE_ROW_COUNT = "sourceCandleRowCount";
    public static final String ENSURED_MONTH_COUNT = "ensuredMonthCount";
    public static final String AFFECTED_ROW_COUNT = "affectedRowCount";
    public static final String SELECTED_SYMBOL_COUNT = "selectedSymbolCount";
    public static final String GENERATED_WINDOW_COUNT = "generatedWindowCount";
    public static final String SKIPPED_WINDOW_COUNT = "skippedWindowCount";
    public static final String PLANNED_RUN_COUNT = "plannedRunCount";
    public static final String COMPLETED_RUN_COUNT = "completedRunCount";
    public static final String WAITING_RUN_COUNT = "waitingRunCount";
    public static final String STALE_RUN_COUNT = "staleRunCount";
    public static final String FAILED_RUN_COUNT = "failedRunCount";
    public static final String RETRY_EXHAUSTED_RUN_COUNT = "retryExhaustedRunCount";
    public static final String EXPECTED_SYMBOL_COUNT = "expectedSymbolCount";
    public static final String COMPLETED_SYMBOL_COUNT = "completedSymbolCount";
    public static final String STALE_SYMBOL_COUNT = "staleSymbolCount";
    public static final String FAILED_SYMBOL_COUNT = "failedSymbolCount";
    public static final String RETRY_EXHAUSTED_SYMBOL_COUNT = "retryExhaustedSymbolCount";
    public static final String PENDING_SYMBOL_COUNT = "pendingSymbolCount";
    public static final String EXPECTED_FILE_COUNT = "expectedFileCount";
    public static final String READY_FILE_COUNT = "readyFileCount";
    public static final String MISSING_FILE_COUNT = "missingFileCount";
    public static final String CHECK_ERROR_FILE_COUNT = "checkErrorFileCount";
    public static final String OBSERVED_SYMBOL_COUNT = "observedSymbolCount";
    public static final String CREATED_SYMBOL_COUNT = "createdSymbolCount";
    public static final String UPDATED_SYMBOL_COUNT = "updatedSymbolCount";
    public static final String STATUS_CHANGED_SYMBOL_COUNT = "statusChangedSymbolCount";
    public static final String DELISTED_BY_ABSENCE_COUNT = "delistedByAbsenceCount";
    public static final String ARCHIVE_CATALOG_SYMBOL_COUNT = "archiveCatalogSymbolCount";
    public static final String ARCHIVE_AVAILABLE_SYMBOL_COUNT = "archiveAvailableSymbolCount";
    public static final String DATABASE_PRESENT_SYMBOL_COUNT = "databasePresentSymbolCount";
    public static final String MISSING_SYMBOL_COUNT = "missingSymbolCount";
    public static final String CATALOG_SYMBOL_COUNT = "catalogSymbolCount";
    public static final String MONTH_SOURCE_SYMBOL_COUNT = "monthSourceSymbolCount";
    public static final String TASK_COUNT = "taskCount";
    public static final String COMPLETED_TASK_COUNT = "completedTaskCount";
    public static final String FAILED_TASK_COUNT = "failedTaskCount";
    public static final String SOURCE_INCOMPLETE_TASK_COUNT = "sourceIncompleteTaskCount";
    public static final String AGGREGATED_ROW_COUNT = "aggregatedRowCount";
    public static final String GENERATED_FEATURE_COUNT = "generatedFeatureCount";
    public static final String AFFECTED_FEATURE_COUNT = "affectedFeatureCount";
    public static final String SKIPPED_FEATURE_COUNT = "skippedFeatureCount";

    private static final Map<String, Descriptor> JOB_DESCRIPTORS = Map.ofEntries(
        descriptor(DISCOVER_MONTHLY_JOB, "MONTHLY_DISCOVERY", "INGESTION"),
        descriptor(INGEST_PENDING_JOB, "PENDING_INGESTION", "INGESTION"),
        descriptor(INGEST_SINGLE_JOB, "SINGLE_FILE_INGESTION", "INGESTION"),
        descriptor(DISCOVER_AND_INGEST_JOB, "DISCOVERY_AND_INGESTION", "INGESTION"),
        descriptor(ENSURE_CANDLE_PARTITIONS_JOB, "CANDLE_PARTITION_PREPARATION", "PROCESSING"),
        descriptor(AGGREGATE_CANDLES_JOB, "CANDLE_AGGREGATION", "PROCESSING"),
        descriptor(GENERATE_CHART_WINDOW_FEATURES_JOB, "FEATURE_GENERATION", "PROCESSING"),
        descriptor(RUN_DAILY_PIPELINE_JOB, "DAILY_PIPELINE", "PIPELINE"),
        descriptor(RUN_MANUAL_DAILY_PIPELINE_JOB, "MANUAL_DAILY_PIPELINE", "PIPELINE"),
        descriptor(AUDIT_HISTORICAL_DAY_JOB, "HISTORICAL_DAY_AUDIT", "AUDIT"),
        descriptor(RUN_HISTORICAL_MONTH_RECOVERY_JOB, "HISTORICAL_MONTH_RECOVERY", "RECOVERY")
    );
    private static final Set<String> PUBLIC_PARAMETERS = buildPublicParameters();
    private static final Set<String> PUBLIC_METRICS = Set.of(
        SCANNED_FILE_COUNT, CREATED_FILE_COUNT, EXISTING_FILE_COUNT, SELECTED_FILE_COUNT,
        IMPORTED_FILE_COUNT, FAILED_FILE_COUNT, PARSED_ROW_COUNT, SOURCE_CANDLE_ROW_COUNT,
        ENSURED_MONTH_COUNT, AFFECTED_ROW_COUNT, SELECTED_SYMBOL_COUNT, GENERATED_WINDOW_COUNT,
        SKIPPED_WINDOW_COUNT, PLANNED_RUN_COUNT, COMPLETED_RUN_COUNT, WAITING_RUN_COUNT,
        STALE_RUN_COUNT, FAILED_RUN_COUNT, RETRY_EXHAUSTED_RUN_COUNT, OBSERVED_SYMBOL_COUNT,
        EXPECTED_SYMBOL_COUNT, COMPLETED_SYMBOL_COUNT, STALE_SYMBOL_COUNT, FAILED_SYMBOL_COUNT,
        RETRY_EXHAUSTED_SYMBOL_COUNT, PENDING_SYMBOL_COUNT, EXPECTED_FILE_COUNT, READY_FILE_COUNT,
        MISSING_FILE_COUNT, CHECK_ERROR_FILE_COUNT,
        CREATED_SYMBOL_COUNT, UPDATED_SYMBOL_COUNT, STATUS_CHANGED_SYMBOL_COUNT,
        DELISTED_BY_ABSENCE_COUNT, ARCHIVE_CATALOG_SYMBOL_COUNT, ARCHIVE_AVAILABLE_SYMBOL_COUNT,
        DATABASE_PRESENT_SYMBOL_COUNT, MISSING_SYMBOL_COUNT, CATALOG_SYMBOL_COUNT,
        MONTH_SOURCE_SYMBOL_COUNT, TASK_COUNT, COMPLETED_TASK_COUNT, FAILED_TASK_COUNT,
        SOURCE_INCOMPLETE_TASK_COUNT, AGGREGATED_ROW_COUNT, GENERATED_FEATURE_COUNT,
        AFFECTED_FEATURE_COUNT, SKIPPED_FEATURE_COUNT
    );
    private static final Set<String> WARNING_METRICS = Set.of(
        WAITING_RUN_COUNT,
        STALE_RUN_COUNT,
        FAILED_RUN_COUNT,
        RETRY_EXHAUSTED_RUN_COUNT,
        STALE_SYMBOL_COUNT,
        FAILED_SYMBOL_COUNT,
        RETRY_EXHAUSTED_SYMBOL_COUNT,
        PENDING_SYMBOL_COUNT,
        MISSING_FILE_COUNT,
        CHECK_ERROR_FILE_COUNT,
        FAILED_FILE_COUNT,
        FAILED_TASK_COUNT,
        SOURCE_INCOMPLETE_TASK_COUNT
    );

    private BinanceBatchObservationContract() {
    }

    public static Descriptor descriptor(String jobName) {
        return JOB_DESCRIPTORS.getOrDefault(jobName, new Descriptor("OTHER", "OTHER"));
    }

    public static Set<String> publicParameters() {
        return PUBLIC_PARAMETERS;
    }

    public static Set<String> publicMetrics() {
        return PUBLIC_METRICS;
    }

    public static Set<String> warningMetrics() {
        return WARNING_METRICS;
    }

    public static boolean isDailyPipeline(String jobName) {
        return RUN_DAILY_PIPELINE_JOB.equals(jobName) || RUN_MANUAL_DAILY_PIPELINE_JOB.equals(jobName);
    }

    public static boolean isHistoricalRecovery(String jobName) {
        return RUN_HISTORICAL_MONTH_RECOVERY_JOB.equals(jobName);
    }

    public static String inferredTriggerType(String jobName) {
        return RUN_DAILY_PIPELINE_JOB.equals(jobName) ? AUTOMATIC_TRIGGER_TYPE : MANUAL_TRIGGER_TYPE;
    }

    private static Map.Entry<String, Descriptor> descriptor(String jobName, String jobType, String category) {
        return Map.entry(jobName, new Descriptor(jobType, category));
    }

    private static Set<String> buildPublicParameters() {
        Set<String> parameters = new LinkedHashSet<>();
        parameters.add(REQUESTED_JOB_PARAMETER);
        parameters.add(REQUESTED_AT_PARAMETER);
        parameters.add(TRIGGER_TYPE_PARAMETER);
        for (BinanceBatchOption option : BinanceBatchOption.values()) parameters.add(option.parameterName());
        return Set.copyOf(parameters);
    }

    public record Descriptor(String jobType, String category) {
    }
}
