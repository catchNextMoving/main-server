package wcwdfu.weasel.batch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class BatchPackageBoundaryTest {

    private static final String BINANCE_PACKAGE = "wcwdfu.weasel.batch.binance.";
    private static final Set<String> USE_CASES = Set.of("daily", "recovery", "audit", "importing");
    private static final Set<String> SHARED_CAPABILITIES = Set.of(
        "ingestion", "aggregation", "partition", "catalog", "infra", "manual", "config", "period"
    );
    private static final Map<String, Set<String>> FORBIDDEN_INTERNAL_DEPENDENCIES = Map.ofEntries(
        Map.entry("daily.preparation", Set.of("daily.execution", "daily.coordination")),
        Map.entry("daily.execution", Set.of("daily.coordination")),
        Map.entry("recovery.manifest", Set.of("recovery.execution")),
        Map.entry("importing.discovery", Set.of("importing.pending")),
        Map.entry("importing.pending", Set.of("importing.discovery")),
        Map.entry("ingestion.parsing", Set.of("ingestion.validation", "ingestion.persistence")),
        Map.entry("ingestion.validation", Set.of("ingestion.persistence")),
        Map.entry("ingestion.persistence", Set.of("ingestion.validation")),
        Map.entry("catalog.observation", Set.of("catalog.persistence")),
        Map.entry("catalog.persistence", Set.of("catalog.observation")),
        Map.entry("infra.archive", Set.of("infra.download", "infra.exchange", "infra.lock")),
        Map.entry("infra.download", Set.of("infra.archive", "infra.exchange", "infra.lock")),
        Map.entry("infra.exchange", Set.of("infra.archive", "infra.download", "infra.lock"))
    );
    private static final Pattern PACKAGE = Pattern.compile("(?m)^package ([\\w.]+);");
    private static final Pattern IMPORT = Pattern.compile("(?m)^import (?:static )?([\\w.]+);");

    @Test
    void useCasesStayIndependentAndSharedCapabilitiesDoNotDependOnTheirCallers() throws IOException {
        Path sources = Path.of("src/main/java/wcwdfu/weasel/batch");
        assertThat(sources).isDirectory();
        List<String> violations = new ArrayList<>();
        try (var paths = Files.walk(sources)) {
            for (Path path : paths.filter(file -> file.toString().endsWith(".java")).toList()) {
                String source = Files.readString(path);
                var packageMatcher = PACKAGE.matcher(source);
                assertThat(packageMatcher.find()).as("Package declaration in %s", path).isTrue();
                String owner = binanceBoundary(packageMatcher.group(1));
                String ownerPackage = packageMatcher.group(1).replace(BINANCE_PACKAGE, "");
                boolean shared = SHARED_CAPABILITIES.contains(owner)
                    || packageMatcher.group(1).startsWith("wcwdfu.weasel.batch.search.feature");
                var imports = IMPORT.matcher(source);
                while (imports.find()) {
                    String dependency = binanceBoundary(imports.group(1));
                    boolean callsAnotherUseCase = USE_CASES.contains(owner) && USE_CASES.contains(dependency)
                        && !owner.equals(dependency);
                    boolean sharedDependsOnCaller = shared
                        && (USE_CASES.contains(dependency) || dependency.equals("launch"));
                    boolean internalDependsOnCaller = FORBIDDEN_INTERNAL_DEPENDENCIES
                        .getOrDefault(ownerPackage, Set.of()).stream()
                        .anyMatch(forbidden -> imports.group(1).startsWith(BINANCE_PACKAGE + forbidden + "."));
                    boolean implementationDependsOnJob = imports.group(1).startsWith("wcwdfu.weasel.batch.")
                        && imports.group(1).contains(".job.")
                        && !packageMatcher.group(1).endsWith(".job") && !owner.equals("launch");
                    if (callsAnotherUseCase || sharedDependsOnCaller || internalDependsOnCaller
                        || implementationDependsOnJob) {
                        violations.add(path.getFileName() + " -> " + imports.group(1));
                    }
                }
            }
        }
        assertThat(violations).as("Use-case dependency boundaries").isEmpty();
    }

    private String binanceBoundary(String name) {
        if (!name.startsWith(BINANCE_PACKAGE)) return "";
        return name.substring(BINANCE_PACKAGE.length()).split("\\.")[0];
    }
}
