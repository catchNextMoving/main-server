package wcwdfu.weasel.batch

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.regex.Matcher
import java.util.regex.Pattern

class BatchPackageBoundaryTest {
    @Test
    @kotlin.Throws(IOException::class)
    fun useCasesStayIndependentAndSharedCapabilitiesDoNotDependOnTheirCallers() {
        val sources = Path.of("src/main/kotlin/wcwdfu/weasel/batch")
        Assertions.assertThat(sources).isDirectory()
        val violations: MutableList<String> = ArrayList<String>()
        Files.walk(sources).use { paths ->
            for (path in paths.filter { file: Path -> file.toString().endsWith(".kt") }.toList()) {
                val source = Files.readString(path)
                val packageMatcher: Matcher = PACKAGE.matcher(source)
                Assertions.assertThat(packageMatcher.find()).`as`("Package declaration in %s", path).isTrue()
                val owner = binanceBoundary(packageMatcher.group(1))
                val ownerPackage: String? = packageMatcher.group(1).replace(BINANCE_PACKAGE, "")
                val shared = SHARED_CAPABILITIES.contains(owner)
                        || packageMatcher.group(1).startsWith("wcwdfu.weasel.batch.search.feature")
                val imports: Matcher = IMPORT.matcher(source)
                while (imports.find()) {
                    val dependency = binanceBoundary(imports.group(1))
                    val callsAnotherUseCase = USE_CASES.contains(owner) && USE_CASES.contains(dependency)
                            && (owner != dependency)
                    val sharedDependsOnCaller = shared
                            && (USE_CASES.contains(dependency) || dependency == "launch")
                    val internalDependsOnCaller: Boolean = FORBIDDEN_INTERNAL_DEPENDENCIES
                        .getOrDefault(ownerPackage, mutableSetOf<kotlin.String>()).stream()
                        .anyMatch { forbidden: String ->
                            imports.group(1).startsWith(BINANCE_PACKAGE + forbidden + ".")
                        }
                    val implementationDependsOnJob = imports.group(1).startsWith("wcwdfu.weasel.batch.")
                            && imports.group(1).contains(".job.")
                            && !packageMatcher.group(1).endsWith(".job") && (owner != "launch")
                    if (callsAnotherUseCase || sharedDependsOnCaller || internalDependsOnCaller
                        || implementationDependsOnJob
                    ) { violations.add(path.getFileName().toString() + " -> " + imports.group(1)) }
                }
            }
        }
        Assertions.assertThat<String?>(violations).`as`("Use-case dependency boundaries").isEmpty()
    }

    private fun binanceBoundary(name: String): String {
        if (!name.startsWith(BINANCE_PACKAGE)) return ""
        return name.substring(BINANCE_PACKAGE.length).split("\\.".toRegex()).dropLastWhile { it.isEmpty() }
            .toTypedArray()[0]
    }

    companion object {
        private const val BINANCE_PACKAGE = "wcwdfu.weasel.batch.binance."
        private val USE_CASES: MutableSet<String> = mutableSetOf<String>("daily", "recovery", "audit", "importing")
        private val SHARED_CAPABILITIES: MutableSet<String> = mutableSetOf<String>(
            "ingestion", "aggregation", "partition", "catalog", "infra", "manual", "config", "period"
        )
        private val FORBIDDEN_INTERNAL_DEPENDENCIES: MutableMap<String, MutableSet<String>> =
            java.util.Map.ofEntries<String?, MutableSet<String>?>(
                java.util.Map.entry<String?, MutableSet<String>?>(
                    "daily.preparation",
                    mutableSetOf<String>("daily.execution", "daily.coordination")
                ),
                java.util.Map.entry<String?, MutableSet<String>?>(
                    "daily.execution",
                    mutableSetOf<String>("daily.coordination")
                ),
                java.util.Map.entry<String?, MutableSet<String>?>(
                    "recovery.manifest",
                    mutableSetOf<String>("recovery.execution")
                ),
                java.util.Map.entry<String?, MutableSet<String>?>(
                    "importing.discovery",
                    mutableSetOf<String>("importing.pending")
                ),
                java.util.Map.entry<String?, MutableSet<String>?>(
                    "importing.pending",
                    mutableSetOf<String>("importing.discovery")
                ),
                java.util.Map.entry<String?, MutableSet<String>?>(
                    "ingestion.parsing",
                    mutableSetOf<String>("ingestion.validation", "ingestion.persistence")
                ),
                java.util.Map.entry<String?, MutableSet<String>?>(
                    "ingestion.validation",
                    mutableSetOf<String>("ingestion.persistence")
                ),
                java.util.Map.entry<String?, MutableSet<String>?>(
                    "ingestion.persistence",
                    mutableSetOf<String>("ingestion.validation")
                ),
                java.util.Map.entry<String?, MutableSet<String>?>(
                    "catalog.observation",
                    mutableSetOf<String>("catalog.persistence")
                ),
                java.util.Map.entry<String?, MutableSet<String>?>(
                    "catalog.persistence",
                    mutableSetOf<String>("catalog.observation")
                ),
                java.util.Map.entry<String?, MutableSet<String>?>(
                    "infra.archive",
                    mutableSetOf<String>("infra.download", "infra.exchange", "infra.lock")
                ),
                java.util.Map.entry<String?, MutableSet<String>?>(
                    "infra.download",
                    mutableSetOf<String>("infra.archive", "infra.exchange", "infra.lock")
                ),
                java.util.Map.entry<String?, MutableSet<String>?>(
                    "infra.exchange",
                    mutableSetOf<String>("infra.archive", "infra.download", "infra.lock")
                )
            )
        private val PACKAGE: Pattern = Pattern.compile("(?m)^package ([\\w.]+);?")
        private val IMPORT: Pattern = Pattern.compile("(?m)^import (?:static )?([\\w.]+);?")
    }
}
