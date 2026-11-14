package wcwdfu.weasel.admin.batch.service

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.test.context.assertj.AssertableApplicationContext
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.context.runner.ContextConsumer
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import wcwdfu.weasel.admin.batch.service.UnixSocketManualBatchLauncher.SocketExchange
import java.io.ByteArrayOutputStream
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class UnixSocketManualBatchLauncherTest {
    private val contextRunner = ApplicationContextRunner()
        .withUserConfiguration(TestConfiguration::class.java)
        .withPropertyValues(
            "admin.batch.manual.launcher.mode=unix-socket",
            "admin.batch.manual.launcher.socket.path=/tmp/manual-batch.sock",
            "admin.batch.manual.launcher.socket.timeout-millis=5000"
        )

    @TempDir
    lateinit var tempDirectory: Path

    @Test
    fun applicationContextCreatesUnixSocketLauncher() {
        contextRunner.run(ContextConsumer { context: AssertableApplicationContext ->
            Assertions.assertThat(context).hasNotFailed()
            Assertions.assertThat(
                context.getBean<UnixSocketManualBatchLauncher>(UnixSocketManualBatchLauncher::class.java).mode()
            ).isEqualTo("SYSTEMD_SOCKET")
        })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun sendsOnlyTheNumericRequestIdAndAcceptsStartedResponse() {
        val socketPath = tempDirectory.resolve("manual-batch.sock")
        val received = AtomicReference<String?>()

        ServerSocketChannel.open(StandardProtocolFamily.UNIX).use { server ->
            Executors.newSingleThreadExecutor().use { executor ->
                server.bind(UnixDomainSocketAddress.of(socketPath))
                val serverTask: Future<Any?> = executor.submit<Any?>(Callable {
                    server.accept().use { client ->
                        received.set(readRequest(client))
                        val response = StandardCharsets.US_ASCII.encode("STARTED\n")
                        while (response.hasRemaining()) client.write(response)
                    }
                    null
                })

                val result = UnixSocketManualBatchLauncher(socketPath.toString(), 2000).launch(41L)

                serverTask.get(2, TimeUnit.SECONDS)
                Assertions.assertThat(received.get()).isEqualTo("41\n")
                Assertions.assertThat(result.started).isTrue()
                Assertions.assertThat(result.mode).isEqualTo("SYSTEMD_SOCKET")
                Assertions.assertThat(result.message).isEqualTo("START_REQUESTED")
            }
        }
    }

    @Test
    fun rejectsUnexpectedHostResponse() {
        val launcher = UnixSocketManualBatchLauncher(
            Path.of("unused.sock"),
            Duration.ofSeconds(1),
            SocketExchange { socketPath: Path?, request: String? -> "ERROR\n" }
        )

        Assertions.assertThatThrownBy(ThrowingCallable { launcher.launch(42L) })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessage("Manual batch host launcher rejected the request.")
    }

    @Test
    fun timesOutWithoutLeavingTheRequestReportedAsStarted() {
        val launcher = UnixSocketManualBatchLauncher(
            Path.of("unused.sock"),
            Duration.ofMillis(10),
            SocketExchange { socketPath: Path?, request: String? ->
                try {
                    Thread.sleep(Duration.ofMinutes(1))
                    return@SocketExchange "STARTED\n"
                } catch (exception: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IllegalStateException(exception)
                }
            }
        )

        Assertions.assertThatThrownBy(ThrowingCallable { launcher.launch(43L) })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessage("Manual batch host launcher timed out.")
    }

    @Test
    fun rejectsInvalidRequestIdBeforeOpeningTheSocket() {
        val launcher = UnixSocketManualBatchLauncher(
            Path.of("unused.sock"),
            Duration.ofSeconds(1),
            SocketExchange { socketPath: Path?, request: String? -> "STARTED\n" }
        )

        Assertions.assertThatThrownBy(ThrowingCallable { launcher.launch(0L) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("requestId must be positive.")
    }

    @kotlin.Throws(Exception::class)
    private fun readRequest(client: SocketChannel): String? {
        val request = ByteArrayOutputStream()
        val buffer = ByteBuffer.allocate(32)
        while (true) {
            val read = client.read(buffer)
            if (read < 0) break
            buffer.flip()
            while (buffer.hasRemaining()) request.write(buffer.get().toInt())
            buffer.clear()
        }
        return request.toString(StandardCharsets.US_ASCII)
    }

    @Configuration(proxyBeanMethods = false)
    @Import(UnixSocketManualBatchLauncher::class)
    class TestConfiguration
}
