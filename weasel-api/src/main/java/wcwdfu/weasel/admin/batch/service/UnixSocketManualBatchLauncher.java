package wcwdfu.weasel.admin.batch.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "admin.batch.manual.launcher.mode", havingValue = "unix-socket")
public class UnixSocketManualBatchLauncher implements ManualBatchLauncher {

    private static final int MAX_RESPONSE_BYTES = 128;

    private final Path socketPath;
    private final Duration timeout;
    private final SocketExchange socketExchange;

    @Autowired
    public UnixSocketManualBatchLauncher(
        @Value("${admin.batch.manual.launcher.socket.path:/run/catchnexttrading/manual-batch.sock}") String socketPath,
        @Value("${admin.batch.manual.launcher.socket.timeout-millis:5000}") long timeoutMillis
    ) {
        this(requiredPath(socketPath), Duration.ofMillis(timeoutMillis), UnixSocketManualBatchLauncher::exchange);
    }

    UnixSocketManualBatchLauncher(Path socketPath, Duration timeout, SocketExchange socketExchange) {
        if (socketPath == null) throw new IllegalArgumentException("socketPath is required.");
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive.");
        }
        if (socketExchange == null) throw new IllegalArgumentException("socketExchange is required.");
        this.socketPath = socketPath;
        this.timeout = timeout;
        this.socketExchange = socketExchange;
    }

    @Override
    public String mode() {
        return "SYSTEMD_SOCKET";
    }

    @Override
    public LaunchResult launch(Long requestId) {
        if (requestId == null || requestId < 1) throw new IllegalArgumentException("requestId must be positive.");
        String response = exchangeWithTimeout(requestId + "\n").trim();
        if (!"STARTED".equals(response)) {
            throw new IllegalStateException("Manual batch host launcher rejected the request.");
        }
        return new LaunchResult(true, mode(), "START_REQUESTED");
    }

    private String exchangeWithTimeout(String request) {
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        Future<String> future = executor.submit(() -> socketExchange.exchange(socketPath, request));
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
            future.cancel(true);
            throw new IllegalStateException("Manual batch host launcher timed out.", exception);
        } catch (InterruptedException exception) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while contacting the manual batch host launcher.", exception);
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof RuntimeException runtimeException) throw runtimeException;
            throw new IllegalStateException("Failed to contact the manual batch host launcher.", cause);
        } finally {
            executor.shutdownNow();
        }
    }

    private static String exchange(Path socketPath, String request) {
        try (SocketChannel channel = SocketChannel.open(StandardProtocolFamily.UNIX)) {
            channel.connect(UnixDomainSocketAddress.of(socketPath));
            ByteBuffer requestBuffer = StandardCharsets.US_ASCII.encode(request);
            while (requestBuffer.hasRemaining()) channel.write(requestBuffer);
            channel.shutdownOutput();
            return readResponse(channel);
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to contact the manual batch host launcher.", exception);
        }
    }

    private static String readResponse(SocketChannel channel) throws IOException {
        ByteArrayOutputStream response = new ByteArrayOutputStream();
        ByteBuffer buffer = ByteBuffer.allocate(64);
        while (response.size() <= MAX_RESPONSE_BYTES) {
            int read = channel.read(buffer);
            if (read < 0) break;
            buffer.flip();
            while (buffer.hasRemaining()) {
                byte value = buffer.get();
                if (value == '\n') return response.toString(StandardCharsets.US_ASCII);
                response.write(value);
                if (response.size() > MAX_RESPONSE_BYTES) {
                    throw new IllegalStateException("Manual batch host launcher response is too long.");
                }
            }
            buffer.clear();
        }
        if (response.size() == 0) throw new IllegalStateException("Manual batch host launcher returned no response.");
        return response.toString(StandardCharsets.US_ASCII);
    }

    private static Path requiredPath(String socketPath) {
        if (socketPath == null || socketPath.isBlank()) throw new IllegalArgumentException("socketPath is required.");
        return Path.of(socketPath);
    }

    @FunctionalInterface
    interface SocketExchange {
        String exchange(Path socketPath, String request);
    }
}
