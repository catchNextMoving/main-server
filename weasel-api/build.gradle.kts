import org.springframework.boot.gradle.tasks.bundling.BootJar
import org.springframework.boot.gradle.tasks.run.BootRun

plugins { id("org.springframework.boot") }

dependencies {
    implementation(project(":weasel-core"))
    implementation("me.paulschwarz:spring-dotenv:5.1.0")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-session-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")
    implementation("net.javacrumbs.shedlock:shedlock-spring:7.7.0")
    implementation("net.javacrumbs.shedlock:shedlock-provider-jdbc-template:7.7.0")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.batch:spring-batch-core")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.springframework.boot:spring-boot-webmvc-test")
}

@Suppress("UNCHECKED_CAST")
val testEnvironmentValue = rootProject.extra["testEnvironmentValue"] as (String, String) -> String?
tasks.withType<Test>().configureEach {
    providers.gradleProperty("analysisImageFixtureDir").orNull?.let { systemProperty("analysisImageFixtureDir", it) }
    systemProperty("logging.file.name", layout.buildDirectory.file("test-logs/weasel-api.json").get().asFile.absolutePath)
    mapOf("TEST_DB_URL" to "DB_LOCAL_URL", "TEST_DB_USERNAME" to "DB_LOCAL_USERNAME", "TEST_DB_PASSWORD" to "DB_LOCAL_PASSWORD")
        .forEach { (testName, localName) -> testEnvironmentValue(testName, localName)?.let { environment(testName, it) } }
}

tasks.named<BootRun>("bootRun") { workingDir = rootProject.projectDir }
tasks.named<BootJar>("bootJar") { archiveFileName = "weasel-api.jar" }

// Logging is JVM-global, while Spring contexts for local and production profiles are cached.
// Keep the production log contract in its own worker so other contexts cannot replace its appenders.
val productionMonitoringTest by tasks.registering(Test::class) {
    group = "verification"
    description = "Verifies production security and structured logging in an isolated JVM."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include("**/ProductionMonitoringSecurityTest.class")
    useJUnitPlatform { includeTags("medium") }
}
listOf("test", "mediumTest").forEach { taskName ->
    tasks.named<Test>(taskName) {
        exclude("**/ProductionMonitoringSecurityTest.class")
        dependsOn(productionMonitoringTest)
    }
}

// Operator-only fixture tool: deliberately absent from the production bootJar.
val loadTest by sourceSets.creating
configurations[loadTest.implementationConfigurationName].extendsFrom(configurations.implementation.get())
configurations[loadTest.runtimeOnlyConfigurationName].extendsFrom(configurations.runtimeOnly.get())
dependencies { testImplementation(loadTest.output) }
tasks.register<BootJar>("loadFixtureBootJar") {
    group = "verification"
    description = "Builds the internal synthetic-account/session fixture CLI (not the API)."
    archiveFileName = "weasel-load-fixture.jar"
    mainClass = "wcwdfu.weasel.loadtest.LoadFixture"
    targetJavaVersion = JavaVersion.VERSION_25
    classpath(loadTest.runtimeClasspath)
}
