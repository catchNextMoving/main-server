package wcwdfu.weasel.admin.batch.service

interface ManualBatchLauncher {
    fun mode(): String

    fun launch(requestId: Long): LaunchResult

    @kotlin.jvm.JvmRecord
    data class LaunchResult(val started: Boolean, val mode: String?, val message: String?)
}
