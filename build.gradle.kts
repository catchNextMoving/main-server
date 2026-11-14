import io.spring.gradle.dependencymanagement.dsl.DependencyManagementExtension
import org.jetbrains.kotlin.allopen.gradle.AllOpenExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    id("org.springframework.boot") version "4.1.2" apply false
    id("io.spring.dependency-management") version "1.1.7" apply false
    kotlin("jvm") version "2.3.21" apply false
    kotlin("plugin.spring") version "2.3.21" apply false
    kotlin("plugin.jpa") version "2.3.21" apply false
}

val resolvedVersion = providers.gradleProperty("releaseVersion")
    .orElse(providers.environmentVariable("RELEASE_VERSION"))
    .getOrElse("0.1.0-SNAPSHOT")

val localEnvironment = mutableMapOf<String, String>()
val localEnvironmentFile = rootProject.file(".env")
if (localEnvironmentFile.isFile) {
    localEnvironmentFile.forEachLine { line ->
        val normalized = line.trim()
        val separator = normalized.indexOf('=')
        if (normalized.isNotEmpty() && !normalized.startsWith("#") && separator > 0) {
            val key = normalized.substring(0, separator).trim()
            var value = normalized.substring(separator + 1).trim()
            if (value.length >= 2 && ((value.startsWith('"') && value.endsWith('"')) ||
                    (value.startsWith('\'') && value.endsWith('\'')))) value = value.substring(1, value.length - 1)
            localEnvironment[key] = value
        }
    }
}

extra["testEnvironmentValue"] = { primary: String, fallback: String ->
    System.getenv(primary)?.takeIf { it.isNotEmpty() }
        ?: System.getenv(fallback)?.takeIf { it.isNotEmpty() }
        ?: localEnvironment[fallback]?.takeIf { it.isNotEmpty() }
        ?: localEnvironment[primary]?.takeIf { it.isNotEmpty() }
}

allprojects {
    group = "wcwdfu"
    version = resolvedVersion
    repositories { mavenCentral() }
}

subprojects {
    apply(plugin = "org.jetbrains.kotlin.jvm")
    apply(plugin = "org.jetbrains.kotlin.plugin.spring")
    apply(plugin = "org.jetbrains.kotlin.plugin.jpa")
    apply(plugin = "io.spring.dependency-management")

    configure<DependencyManagementExtension> {
        imports { mavenBom(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES) }
    }
    configure<JavaPluginExtension> { toolchain { languageVersion = JavaLanguageVersion.of(25) } }
    configure<KotlinJvmProjectExtension> {
        jvmToolchain(25)
        compilerOptions { freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property", "-Xemit-jvm-type-annotations") }
    }
    configure<AllOpenExtension> {
        annotation("jakarta.persistence.Entity")
        annotation("jakarta.persistence.MappedSuperclass")
        annotation("jakarta.persistence.Embeddable")
    }
    dependencies {
        "implementation"("org.jetbrains.kotlin:kotlin-reflect")
        "implementation"("tools.jackson.module:jackson-module-kotlin")
        "testImplementation"("org.springframework.boot:spring-boot-starter-test")
        "testImplementation"("org.mockito.kotlin:mockito-kotlin:6.4.0")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    tasks.named<Test>("test") { useJUnitPlatform() }
    val sourceSets = extensions.getByType<SourceSetContainer>()
    tasks.register<Test>("smallTest") {
        group = "verification"
        description = "Runs tests that do not use Spring context or external infrastructure."
        testClassesDirs = sourceSets["test"].output.classesDirs
        classpath = sourceSets["test"].runtimeClasspath
        useJUnitPlatform { excludeTags("medium", "large") }
        shouldRunAfter(tasks.named("test"))
    }
    tasks.register<Test>("mediumTest") {
        group = "verification"
        description = "Runs Spring context and real infrastructure integration tests."
        testClassesDirs = sourceSets["test"].output.classesDirs
        classpath = sourceSets["test"].runtimeClasspath
        useJUnitPlatform { includeTags("medium") }
        shouldRunAfter(tasks.named("smallTest"))
    }
    tasks.register<Test>("largeTest") {
        group = "verification"
        description = "Runs opt-in live smoke and end-to-end tests."
        testClassesDirs = sourceSets["test"].output.classesDirs
        classpath = sourceSets["test"].runtimeClasspath
        useJUnitPlatform { includeTags("large") }
        shouldRunAfter(tasks.named("mediumTest"))
    }
}

tasks.register("verifyTestClassification") {
    group = "verification"
    description = "Checks that infrastructure and live tests have an explicit JUnit category tag."
    doLast {
        val errors = mutableListOf<String>()
        subprojects.forEach { subproject ->
            subproject.fileTree("src/test") {
                include("**/*Test.java", "**/*Tests.java", "**/*Test.kt", "**/*Tests.kt")
            }.forEach { testFile ->
                val source = testFile.readText().replace("@org.junit.jupiter.api.Tag", "@Tag")
                val medium = source.contains("@Tag(\"medium\")")
                val large = source.contains("@Tag(\"large\")")
                val relativePath = rootProject.relativePath(testFile)
                if (medium && large) errors += "$relativePath: cannot be both medium and large"
                val springOrInfrastructure = listOf(
                    "@SpringBootTest", "@WebMvcTest", "@DataJpaTest", "@JdbcTest", "@ContextConfiguration",
                    "MockMvcBuilders.", "Flyway.configure()", "DriverManager.getConnection("
                ).any(source::contains)
                if (springOrInfrastructure && !medium && !large)
                    errors += "$relativePath: Spring context or real infrastructure requires @Tag(\"medium\") or @Tag(\"large\")"
                val live = testFile.name.contains("LiveSmoke") || source.contains("@EnabledIfEnvironmentVariable")
                if (live && !large) errors += "$relativePath: live tests require @Tag(\"large\")"
            }
        }
        if (errors.isNotEmpty()) throw GradleException(errors.joinToString(System.lineSeparator()))
    }
}

subprojects { tasks.withType<Test>().configureEach { dependsOn(rootProject.tasks.named("verifyTestClassification")) } }
