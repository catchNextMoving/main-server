package wcwdfu.weasel.batch.search.sidecar;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.infra.lock.PostgresSessionAdvisoryLockManager;

@Component
public class SearchV2SidecarCommandRunner implements ApplicationRunner, ExitCodeGenerator {

    private static final Logger log = LoggerFactory.getLogger(SearchV2SidecarCommandRunner.class);
    private static final String COMMAND_PROPERTY = "search.sidecar.command";
    private static final String ADVISORY_LOCK = "weasel:search:v2-sidecar-build";
    private static final int TEMPORARY_LOCK_CONTENTION_EXIT_CODE = 75;

    private final Environment environment;
    private final SearchV2SidecarService service;
    private final SearchLocalMigrationService localMigrationService;
    private final PostgresSessionAdvisoryLockManager advisoryLockManager;
    private int exitCode;

    public SearchV2SidecarCommandRunner(
        Environment environment,
        SearchV2SidecarService service,
        SearchLocalMigrationService localMigrationService,
        PostgresSessionAdvisoryLockManager advisoryLockManager
    ) {
        this.environment = environment;
        this.service = service;
        this.localMigrationService = localMigrationService;
        this.advisoryLockManager = advisoryLockManager;
    }

    @Override
    public void run(ApplicationArguments args) {
        String command = environment.getProperty(COMMAND_PROPERTY);
        if (command == null || command.isBlank()) return;

        var lockHandle = advisoryLockManager.tryAcquire(ADVISORY_LOCK);
        if (lockHandle.isEmpty()) {
            log.warn("Search V2 sidecar command skipped: ALREADY_RUNNING");
            exitCode = TEMPORARY_LOCK_CONTENTION_EXIT_CODE;
            return;
        }
        try (var ignored = lockHandle.orElseThrow()) {
            switch (command.trim().toLowerCase(java.util.Locale.ROOT)) {
                case "migrate" -> log.info(
                    "Search local migrations executed: {}",
                    localMigrationService.migrate()
                );
                case "validate-migrations" -> localMigrationService.validate();
                case "backfill" -> service.backfill();
                case "index" -> service.createIndexesAndValidate();
                case "activate" -> service.activate();
                case "deactivate" -> service.deactivate();
                case "status" -> service.status().forEach(status ->
                    log.info("Search V2 sidecar status: status={}, units={}", status.status(), status.unitCount()));
                default -> throw new IllegalArgumentException("Unsupported search.sidecar.command: " + command);
            }
        } catch (RuntimeException exception) {
            exitCode = 1;
            throw exception;
        }
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }
}
