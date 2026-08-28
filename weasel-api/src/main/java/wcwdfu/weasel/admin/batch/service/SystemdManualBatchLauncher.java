package wcwdfu.weasel.admin.batch.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "admin.batch.manual.launcher.mode", havingValue = "systemd")
public class SystemdManualBatchLauncher implements ManualBatchLauncher {

    private final String systemctlCommand;
    private final String unitPrefix;
    private final Duration timeout;
    private final boolean useSudo;
    private final String sudoCommand;

    public SystemdManualBatchLauncher(
        @Value("${admin.batch.manual.systemd.command:systemctl}") String systemctlCommand,
        @Value("${admin.batch.manual.systemd.unit-prefix:weasel-manual-batch@}") String unitPrefix,
        @Value("${admin.batch.manual.systemd.timeout-seconds:15}") long timeoutSeconds,
        @Value("${admin.batch.manual.systemd.use-sudo:false}") boolean useSudo,
        @Value("${admin.batch.manual.systemd.sudo-command:/usr/bin/sudo}") String sudoCommand
    ) {
        this.systemctlCommand = systemctlCommand;
        this.unitPrefix = unitPrefix;
        this.timeout = Duration.ofSeconds(timeoutSeconds);
        this.useSudo = useSudo;
        this.sudoCommand = sudoCommand;
    }

    @Override
    public String mode() {
        return "SYSTEMD";
    }

    @Override
    public LaunchResult launch(Long requestId) {
        if (requestId == null || requestId < 1) throw new IllegalArgumentException("requestId must be positive.");
        String unitName = unitPrefix + requestId + ".service";
        Process process = null;
        try {
            process = new ProcessBuilder(command(unitName))
                .redirectErrorStream(true)
                .start();
            boolean completed = process.waitFor(timeout.toSeconds(), TimeUnit.SECONDS);
            if (!completed) {
                process.destroyForcibly();
                throw new IllegalStateException("systemctl start timed out for " + unitName);
            }
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            if (process.exitValue() != 0) {
                throw new IllegalStateException("systemctl start failed for " + unitName + ": " + output);
            }
            return new LaunchResult(true, mode(), output.isBlank() ? "START_REQUESTED" : output);
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to execute systemctl for " + unitName, exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while starting " + unitName, exception);
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    private List<String> command(String unitName) {
        List<String> command = new ArrayList<>();
        if (useSudo) {
            command.add(sudoCommand);
            command.add("--non-interactive");
        }
        command.add(systemctlCommand);
        command.add("--no-block");
        command.add("start");
        command.add(unitName);
        return command;
    }
}
