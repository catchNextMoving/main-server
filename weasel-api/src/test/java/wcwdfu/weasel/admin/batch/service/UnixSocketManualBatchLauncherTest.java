package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

class UnixSocketManualBatchLauncherTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withUserConfiguration(TestConfiguration.class)
        .withPropertyValues(
            "admin.batch.manual.launcher.mode=unix-socket",
            "admin.batch.manual.launcher.socket.path=/tmp/manual-batch.sock",
            "admin.batch.manual.launcher.socket.timeout-millis=5000"
        );

    @TempDir
    Path tempDirectory;

    @Test
    void applicationContextCreatesUnixSocketLauncher() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(UnixSocketManualBatchLauncher.class).mode()).isEqualTo("SYSTEMD_SOCKET");
        });
    }

    @Test
    void sendsOnlyTheNumericRequestIdAndAcceptsStartedResponse() throws Exception {
        Path socketPath = tempDirectory.resolve("manual-batch.sock");
        AtomicReference<String> received = new AtomicReference<>();

        try (
            ServerSocketChannel server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
            var executor = Executors.newSingleThreadExecutor()
        ) {
            server.bind(UnixDomainSocketAddress.of(socketPath));
            var serverTask = executor.submit(() -> {
                try (SocketChannel client = server.accept()) {
                    received.set(readRequest(client));
                    ByteBuffer response = StandardCharsets.US_ASCII.encode("STARTED\n");
                    while (response.hasRemaining()) client.write(response);
                }
                return null;
            });

            var result = new UnixSocketManualBatchLauncher(socketPath.toString(), 2_000).launch(41L);

            serverTask.get(2, TimeUnit.SECONDS);
            assertThat(received.get()).isEqualTo("41\n");
            assertThat(result.started()).isTrue();
            assertThat(result.mode()).isEqualTo("SYSTEMD_SOCKET");
            assertThat(result.message()).isEqualTo("START_REQUESTED");
        }
    }

    @Test
    void rejectsUnexpectedHostResponse() {
        UnixSocketManualBatchLauncher launcher = new UnixSocketManualBatchLauncher(
            Path.of("unused.sock"),
            Duration.ofSeconds(1),
            (socketPath, request) -> "ERROR\n"
        );

        assertThatThrownBy(() -> launcher.launch(42L))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Manual batch host launcher rejected the request.");
    }

    @Test
    void timesOutWithoutLeavingTheRequestReportedAsStarted() {
        UnixSocketManualBatchLauncher launcher = new UnixSocketManualBatchLauncher(
            Path.of("unused.sock"),
            Duration.ofMillis(10),
            (socketPath, request) -> {
                try {
                    Thread.sleep(Duration.ofMinutes(1));
                    return "STARTED\n";
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }
        );

        assertThatThrownBy(() -> launcher.launch(43L))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Manual batch host launcher timed out.");
    }

    @Test
    void rejectsInvalidRequestIdBeforeOpeningTheSocket() {
        UnixSocketManualBatchLauncher launcher = new UnixSocketManualBatchLauncher(
            Path.of("unused.sock"),
            Duration.ofSeconds(1),
            (socketPath, request) -> "STARTED\n"
        );

        assertThatThrownBy(() -> launcher.launch(0L))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("requestId must be positive.");
    }

    private String readRequest(SocketChannel client) throws Exception {
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        ByteBuffer buffer = ByteBuffer.allocate(32);
        while (true) {
            int read = client.read(buffer);
            if (read < 0) break;
            buffer.flip();
            while (buffer.hasRemaining()) request.write(buffer.get());
            buffer.clear();
        }
        return request.toString(StandardCharsets.US_ASCII);
    }

    @Configuration(proxyBeanMethods = false)
    @Import(UnixSocketManualBatchLauncher.class)
    static class TestConfiguration {
    }
}
