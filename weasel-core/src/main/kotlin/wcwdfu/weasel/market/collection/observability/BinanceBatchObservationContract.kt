package wcwdfu.weasel.market.collection.observability

object BinanceBatchObservationContract {
    const val REQUESTED_JOB_PARAMETER: String = "requestedJob"
    const val REQUESTED_AT_PARAMETER: String = "requestedAt"
    const val TRIGGER_TYPE_PARAMETER: String = "triggerType"
    val MANUAL_REQUEST_ID: String? = BinanceBatchOption.MANUAL_REQUEST_ID.parameterName()
    val TARGET_MONTH_PARAMETER: String? = BinanceBatchOption.TARGET_MONTH.parameterName()
    const val AUTOMATIC_TRIGGER_TYPE: String = "AUTOMATIC"
    const val MANUAL_TRIGGER_TYPE: String = "MANUAL"
    const val METRICS_UNREADABLE_ERROR: String = "EXECUTION_CONTEXT_UNREADABLE"

    const val DISCOVER_MONTHLY_JOB: String = "discoverMonthlyKlineJob"
    const val INGEST_PENDING_JOB: String = "ingestPendingKlineJob"
    const val INGEST_SINGLE_JOB: String = "ingestSingleKlineFileJob"
    const val DISCOVER_AND_INGEST_JOB: String = "discoverAndIngestKlineJob"
    const val ENSURE_CANDLE_PARTITIONS_JOB: String = "ensureCandlePartitionsJob"
    const val AGGREGATE_CANDLES_JOB: String = "aggregateKlineCandlesJob"
    const val GENERATE_CHART_WINDOW_FEATURES_JOB: String = "generateChartWindowFeaturesJob"
    const val RUN_DAILY_PIPELINE_JOB: String = "runDailyMarketDataPipelineJob"
    const val RUN_MANUAL_DAILY_PIPELINE_JOB: String = "runManualDailyMarketDataPipelineJob"
    const val AUDIT_HISTORICAL_DAY_JOB: String = "auditHistoricalBinanceDayJob"
    const val RUN_HISTORICAL_MONTH_RECOVERY_JOB: String = "runHistoricalMonthRecoveryJob"

    const val SCANNED_FILE_COUNT: String = "scannedFileCount"
    const val CREATED_FILE_COUNT: String = "createdFileCount"
    const val EXISTING_FILE_COUNT: String = "existingFileCount"
    const val SELECTED_FILE_COUNT: String = "selectedFileCount"
    const val IMPORTED_FILE_COUNT: String = "importedFileCount"
    const val FAILED_FILE_COUNT: String = "failedFileCount"
    const val PARSED_ROW_COUNT: String = "parsedRowCount"
    const val SOURCE_CANDLE_ROW_COUNT: String = "sourceCandleRowCount"
    const val ENSURED_MONTH_COUNT: String = "ensuredMonthCount"
    const val AFFECTED_ROW_COUNT: String = "affectedRowCount"
    const val SELECTED_SYMBOL_COUNT: String = "selectedSymbolCount"
    const val GENERATED_WINDOW_COUNT: String = "generatedWindowCount"
    const val SKIPPED_WINDOW_COUNT: String = "skippedWindowCount"
    const val PLANNED_RUN_COUNT: String = "plannedRunCount"
    const val COMPLETED_RUN_COUNT: String = "completedRunCount"
    const val WAITING_RUN_COUNT: String = "waitingRunCount"
    const val STALE_RUN_COUNT: String = "staleRunCount"
    const val FAILED_RUN_COUNT: String = "failedRunCount"
    const val RETRY_EXHAUSTED_RUN_COUNT: String = "retryExhaustedRunCount"
    const val EXPECTED_SYMBOL_COUNT: String = "expectedSymbolCount"
    const val COMPLETED_SYMBOL_COUNT: String = "completedSymbolCount"
    const val STALE_SYMBOL_COUNT: String = "staleSymbolCount"
    const val FAILED_SYMBOL_COUNT: String = "failedSymbolCount"
    const val RETRY_EXHAUSTED_SYMBOL_COUNT: String = "retryExhaustedSymbolCount"
    const val PENDING_SYMBOL_COUNT: String = "pendingSymbolCount"
    const val EXPECTED_FILE_COUNT: String = "expectedFileCount"
    const val READY_FILE_COUNT: String = "readyFileCount"
    const val MISSING_FILE_COUNT: String = "missingFileCount"
    const val CHECK_ERROR_FILE_COUNT: String = "checkErrorFileCount"
    const val OBSERVED_SYMBOL_COUNT: String = "observedSymbolCount"
    const val CREATED_SYMBOL_COUNT: String = "createdSymbolCount"
    const val UPDATED_SYMBOL_COUNT: String = "updatedSymbolCount"
    const val STATUS_CHANGED_SYMBOL_COUNT: String = "statusChangedSymbolCount"
    const val DELISTED_BY_ABSENCE_COUNT: String = "delistedByAbsenceCount"
    const val ARCHIVE_CATALOG_SYMBOL_COUNT: String = "archiveCatalogSymbolCount"
    const val ARCHIVE_AVAILABLE_SYMBOL_COUNT: String = "archiveAvailableSymbolCount"
    const val DATABASE_PRESENT_SYMBOL_COUNT: String = "databasePresentSymbolCount"
    const val MISSING_SYMBOL_COUNT: String = "missingSymbolCount"
    const val CATALOG_SYMBOL_COUNT: String = "catalogSymbolCount"
    const val MONTH_SOURCE_SYMBOL_COUNT: String = "monthSourceSymbolCount"
    const val TASK_COUNT: String = "taskCount"
    const val COMPLETED_TASK_COUNT: String = "completedTaskCount"
    const val FAILED_TASK_COUNT: String = "failedTaskCount"
    const val SOURCE_INCOMPLETE_TASK_COUNT: String = "sourceIncompleteTaskCount"
    const val AGGREGATED_ROW_COUNT: String = "aggregatedRowCount"
    const val GENERATED_FEATURE_COUNT: String = "generatedFeatureCount"
    const val AFFECTED_FEATURE_COUNT: String = "affectedFeatureCount"
    const val SKIPPED_FEATURE_COUNT: String = "skippedFeatureCount"

    private val JOB_DESCRIPTORS: MutableMap<String, Descriptor> = java.util.Map.ofEntries<String, Descriptor>(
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
    )
    private val PUBLIC_PARAMETERS: MutableSet<String>? = buildPublicParameters()
    private val PUBLIC_METRICS: MutableSet<String> = java.util.Set.of<String>(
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
    )
    private val WARNING_METRICS: MutableSet<String> = java.util.Set.of<String>(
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
    )

    fun descriptor(jobName: String?): Descriptor? {
        return JOB_DESCRIPTORS.getOrDefault(jobName, Descriptor("OTHER", "OTHER"))
    }

    fun publicParameters(): MutableSet<String>? { return PUBLIC_PARAMETERS }

    fun publicMetrics(): MutableSet<String> { return PUBLIC_METRICS }

    fun warningMetrics(): MutableSet<String> { return WARNING_METRICS }

    fun isDailyPipeline(jobName: String?): Boolean {
        return RUN_DAILY_PIPELINE_JOB == jobName || RUN_MANUAL_DAILY_PIPELINE_JOB == jobName
    }

    fun isHistoricalRecovery(jobName: String?): Boolean { return RUN_HISTORICAL_MONTH_RECOVERY_JOB == jobName }

    fun inferredTriggerType(jobName: String?): String {
        return if (RUN_DAILY_PIPELINE_JOB == jobName) AUTOMATIC_TRIGGER_TYPE else MANUAL_TRIGGER_TYPE
    }

    private fun descriptor(
        jobName: String,
        jobType: String?,
        category: String?
    ): MutableMap.MutableEntry<String, Descriptor> {
        return java.util.Map.entry<String, Descriptor>(jobName, Descriptor(jobType, category))
    }

    private fun buildPublicParameters(): MutableSet<String>? {
        val parameters: MutableSet<String> = LinkedHashSet<String>()
        parameters.add(REQUESTED_JOB_PARAMETER)
        parameters.add(REQUESTED_AT_PARAMETER)
        parameters.add(TRIGGER_TYPE_PARAMETER)
        for (option in BinanceBatchOption.entries) parameters.add(option.parameterName())
        return java.util.Set.copyOf<String>(parameters)
    }

    @kotlin.jvm.JvmRecord
    data class Descriptor(val jobType: String?, val category: String?)
}
