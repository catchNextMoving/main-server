package wcwdfu.weasel.admin.batch.service

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import wcwdfu.weasel.admin.batch.service.ManualBatchLauncher.LaunchResult
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.TimeUnit

@Component
@ConditionalOnProperty(name = ["admin.batch.manual.launcher.mode"], havingValue = "systemd")
class SystemdManualBatchLauncher(
    @param:Value("\${admin.batch.manual.systemd.command:systemctl}") private val systemctlCommand: String?,
    @param:Value("\${admin.batch.manual.systemd.unit-prefix:weasel-manual-batch@}") private val unitPrefix: String?,
    @Value("\${admin.batch.manual.systemd.timeout-seconds:15}") timeoutSeconds: Long,
    @param:Value("\${admin.batch.manual.systemd.use-sudo:false}") private val useSudo: Boolean,
    @param:Value("\${admin.batch.manual.systemd.sudo-command:/usr/bin/sudo}") private val sudoCommand: String?
) : ManualBatchLauncher {
    private val timeout: Duration

    init { this.timeout = Duration.ofSeconds(timeoutSeconds) }

    override fun mode(): String { return "SYSTEMD" }

    override fun launch(requestId: Long): LaunchResult {
        require(!(requestId == null || requestId < 1)) { "requestId must be positive." }
        val unitName = unitPrefix + requestId + ".service"
        var process: Process? = null
        try {
            process = ProcessBuilder(command(unitName))
                .redirectErrorStream(true)
                .start()
            val completed = process.waitFor(timeout.toSeconds(), TimeUnit.SECONDS)
            if (!completed) {
                process.destroyForcibly()
                throw IllegalStateException("systemctl start timed out for " + unitName)
            }
            val output: String =
                String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim { it <= ' ' }
            check(process.exitValue() == 0) { "systemctl start failed for " + unitName + ": " + output }
            return LaunchResult(true, mode(), if (output.isJavaBlank()) "START_REQUESTED" else output)
        } catch (exception: IOException) {
            throw IllegalStateException("Failed to execute systemctl for " + unitName, exception)
        } catch (exception: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while starting " + unitName, exception)
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly()
        }
    }

    private fun command(unitName: String?): MutableList<String> {
        val command: MutableList<String> = ArrayList<String>()
        if (useSudo) {
            command.add(sudoCommand!!)
            command.add("--non-interactive")
        }
        command.add(systemctlCommand!!)
        command.add("--no-block")
        command.add("start")
        command.add(unitName!!)
        return command
    }
}
