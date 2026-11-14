package wcwdfu.weasel.batch.binance.recovery.manifest

@kotlin.jvm.JvmRecord
data class HistoricalMonthRecoveryTaskRegistration(
    val taskId: Long?,
    val created: Boolean,
    val sourceIncomplete: Boolean
)
