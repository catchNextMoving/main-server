package wcwdfu.weasel.batch.binance.recovery;

record HistoricalMonthRecoveryTaskRegistration(
    Long taskId,
    boolean created,
    boolean sourceIncomplete
) {
}
