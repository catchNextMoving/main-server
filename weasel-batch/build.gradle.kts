import org.springframework.boot.gradle.tasks.bundling.BootJar

plugins { id("org.springframework.boot") }

dependencies {
    implementation(project(":weasel-core"))
    implementation("me.paulschwarz:spring-dotenv:5.1.0")
    implementation("org.springframework.boot:spring-boot-starter-batch")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-json")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
}

@Suppress("UNCHECKED_CAST")
val testEnvironmentValue = rootProject.extra["testEnvironmentValue"] as (String, String) -> String?
tasks.withType<Test>().configureEach {
    mapOf("DB_LOCAL_URL" to "TEST_DB_URL", "DB_LOCAL_USERNAME" to "TEST_DB_USERNAME", "DB_LOCAL_PASSWORD" to "TEST_DB_PASSWORD")
        .forEach { (localName, testName) -> testEnvironmentValue(testName, localName)?.let { environment(localName, it) } }
}

tasks.named<BootJar>("bootJar") { archiveFileName = "weasel-batch.jar" }
