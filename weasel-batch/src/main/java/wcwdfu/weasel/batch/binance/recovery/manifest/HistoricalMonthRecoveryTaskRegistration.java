package wcwdfu.weasel.batch.binance.recovery.manifest;

record HistoricalMonthRecoveryTaskRegistration(
    Long taskId,
    boolean created,
    boolean sourceIncomplete
) {
}
