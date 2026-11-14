package wcwdfu.weasel.admin.batch.service

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import wcwdfu.weasel.admin.batch.service.ManualBatchLauncher.LaunchResult
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.*

@Component
@ConditionalOnProperty(name = ["admin.batch.manual.launcher.mode"], havingValue = "unix-socket")
class UnixSocketManualBatchLauncher(socketPath: Path, timeout: Duration, socketExchange: SocketExchange) :
    ManualBatchLauncher {
    private val socketPath: Path
    private val timeout: Duration
    private val socketExchange: SocketExchange

    @Autowired
    constructor(
        @Value("\${admin.batch.manual.launcher.socket.path:/run/catchnexttrading/manual-batch.sock}") socketPath: String,
        @Value("\${admin.batch.manual.launcher.socket.timeout-millis:5000}") timeoutMillis: Long
    ) : this(
        requiredPath(socketPath)!!,
        Duration.ofMillis(timeoutMillis),
        SocketExchange { socketPath: Path?, request: String? -> Companion.exchange(socketPath!!, request!!) })

    init {
        requireNotNull(socketPath) { "socketPath is required." }
        require(!(timeout == null || timeout.isZero() || timeout.isNegative())) { "timeout must be positive." }
        requireNotNull(socketExchange) { "socketExchange is required." }
        this.socketPath = socketPath
        this.timeout = timeout
        this.socketExchange = socketExchange
    }

    override fun mode(): String { return "SYSTEMD_SOCKET" }

    override fun launch(requestId: Long): LaunchResult {
        require(!(requestId == null || requestId < 1)) { "requestId must be positive." }
        val response: String = exchangeWithTimeout(requestId.toString() + "\n")!!.trim { it <= ' ' }
        check("STARTED" == response) { "Manual batch host launcher rejected the request." }
        return LaunchResult(true, mode(), "START_REQUESTED")
    }

    private fun exchangeWithTimeout(request: String?): String? {
        val executor = Executors.newVirtualThreadPerTaskExecutor()
        val future = executor.submit<String?>(Callable { socketExchange.exchange(socketPath, request) })
        try { return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS) } catch (exception: TimeoutException) {
            future.cancel(true)
            throw IllegalStateException("Manual batch host launcher timed out.", exception)
        } catch (exception: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while contacting the manual batch host launcher.", exception)
        } catch (exception: ExecutionException) {
            val cause = exception.cause
            if (cause is RuntimeException) throw cause
            throw IllegalStateException("Failed to contact the manual batch host launcher.", cause)
        } finally {
            executor.shutdownNow()
        }
    }

    fun interface SocketExchange { fun exchange(socketPath: Path?, request: String?): String? }

    companion object {
        private const val MAX_RESPONSE_BYTES = 128

        private fun exchange(socketPath: Path, request: String): String? {
            try {
                SocketChannel.open(StandardProtocolFamily.UNIX).use { channel ->
                    channel.connect(UnixDomainSocketAddress.of(socketPath))
                    val requestBuffer = StandardCharsets.US_ASCII.encode(request)
                    while (requestBuffer.hasRemaining()) channel.write(requestBuffer)
                    channel.shutdownOutput()
                    return readResponse(channel)
                }
            } catch (exception: IOException) {
                throw IllegalStateException("Failed to contact the manual batch host launcher.", exception)
            }
        }

        @kotlin.Throws(IOException::class)
        private fun readResponse(channel: SocketChannel): String? {
            val response = ByteArrayOutputStream()
            val buffer = ByteBuffer.allocate(64)
            while (response.size() <= MAX_RESPONSE_BYTES) {
                val read = channel.read(buffer)
                if (read < 0) break
                buffer.flip()
                while (buffer.hasRemaining()) {
                    val value = buffer.get()
                    if (value == '\n'.code.toByte()) return response.toString(StandardCharsets.US_ASCII)
                    response.write(value.toInt())
                    check(response.size() <= MAX_RESPONSE_BYTES) { "Manual batch host launcher response is too long." }
                }
                buffer.clear()
            }
            check(response.size() != 0) { "Manual batch host launcher returned no response." }
            return response.toString(StandardCharsets.US_ASCII)
        }

        private fun requiredPath(socketPath: String): Path? {
            require(!(socketPath == null || socketPath.isJavaBlank())) { "socketPath is required." }
            return Path.of(socketPath)
        }
    }
}
