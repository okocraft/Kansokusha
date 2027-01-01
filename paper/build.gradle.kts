import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import org.gradle.api.tasks.bundling.Jar
import xyz.jpenilla.runpaper.task.RunServer
import java.net.URLClassLoader
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.paperNms)
}

apply(from = rootProject.file("gradle/merge-languages.gradle.kts"))

val paperApiVersion = libs.versions.paper.get()
val minecraftVersion = paperApiVersion.substringBefore(".build.")
val paperBuild = paperApiVersion.substringAfter(".build.").substringBefore('-').toInt()
val externalApiTestDirectory = layout.buildDirectory.dir("paper-external-api-integration")
// The fixture project has to be evaluated for its jar task to exist.
evaluationDependsOn(":kansokusha-paper-test-plugin")
val externalApiFixtureJar = project(":kansokusha-paper-test-plugin")
    .tasks.named<Jar>("jar")
val paperShadowJar = tasks.named<ShadowJar>("shadowJar")

val boxCheckout = providers.gradleProperty("boxCheckout")

repositories {
    mavenCentral()
    maven {
        url = uri("https://okocraft.github.io/Box/maven/")
        content { includeGroup("net.okocraft.box") }
    }
    maven {
        url = uri("https://maven.enginehub.org/repo/")
        content {
            includeGroup("com.sk89q.worldedit")
            includeGroup("com.sk89q.worldedit.worldedit-libs")
            includeGroupAndSubgroups("org.enginehub")
        }
    }
    maven {
        url = uri("https://repo.papermc.io/repository/maven-public/")
        content { includeGroup("com.fastasyncworldedit") }
    }
}

paperPlugin {
    paper(libs.paper)
    paperDescriptor()
    jarName = "Kansokusha-Paper-${project.version}"
}

tests {
    junit(libs.junit.bom)
    mockito(libs.mockito)
}

dependencies {
    implementation(projects.kansokushaCommon)
    implementation(libs.mcmsgdef)

    // Compile against the published API. At runtime the integration also checks for the new Stick snapshot.
    if (boxCheckout.isPresent) {
        val box = rootProject.file(boxCheckout.get())
        val version = box.resolve("gradle.properties").inputStream().use {
            Properties().apply { load(it) }.getProperty("version")
        }
        compileOnly(files(
            box.resolve("api/build/libs/box-api-${version}.jar"),
            box.resolve("features/autostore/build/libs/box-autostore-feature-${version}.jar"),
            box.resolve("features/stick/build/libs/box-stick-feature-${version}.jar")
        ))
    } else {
        compileOnly(libs.box.api) { isTransitive = false }
        compileOnly(libs.box.autostore) { isTransitive = false }
        compileOnly(libs.box.stick) { isTransitive = false }
    }
    compileOnly(libs.event4j.api)
    // Provided by WorldEdit at runtime; the integration is optional, so nothing here is packaged.
    compileOnly(libs.worldedit.core) { isTransitive = false }
    compileOnly(libs.worldedit.bukkit) { isTransitive = false }
    compileOnly(libs.fawe.core) { isTransitive = false }

    // The full transitive set needs more repositories; these are the types that mocking WorldEdit's extents and
    // actors has to load.
    // FAWE's copy of WorldEdit's classes has to come first: its types extend classes that WorldEdit itself seals.
    testImplementation(libs.fawe.core) { isTransitive = false }
    testImplementation(libs.worldedit.core) { isTransitive = false }
    testImplementation(libs.worldedit.libs.core) { isTransitive = false }
    testImplementation(libs.lin.bus.tree)
    testImplementation(libs.slf4j.api)
    testRuntimeOnly(libs.slf4j.simple)
}

tasks {
    test {
        systemProperty("org.slf4j.simpleLogger.cacheOutputStream", "true")
        systemProperty("junit.jupiter.extensions.autodetection.enabled", "true")
    }

    runServer {
        build(paperBuild)
        systemProperty("com.mojang.eula.agree", "true")
        systemProperty("paper.disable-plugin-rewriting", "true")
    }

    val paperExternalApiIntegrationTest = register<RunServer>("paperExternalApiIntegrationTest") {
        group = "verification"
        description = "Run the external Paper API fixture against a real Paper server."

        dependsOn(paperShadowJar, externalApiFixtureJar)
        minecraftVersion(minecraftVersion)
        build(paperBuild)
        runDirectory(externalApiTestDirectory.get().asFile)
        pluginJars(
            paperShadowJar.flatMap { it.archiveFile },
            externalApiFixtureJar.flatMap { it.archiveFile }
        )

        systemProperty("com.mojang.eula.agree", "true")
        systemProperty("paper.disable-plugin-rewriting", "true")
        systemProperty(
            "kansokusha.external-api-fixture.result",
            externalApiTestDirectory.get().file("fixture-result.txt").asFile.absolutePath
        )

        doFirst {
            project.delete(externalApiTestDirectory.get().asFile)
        }

        doLast {
            val result = externalApiTestDirectory.get().file("fixture-result.txt").asFile
            check(result.isFile) {
                "External Paper API fixture did not produce a result."
            }
            check(result.readText() == "success") {
                "External Paper API fixture failed:\n" + result.readText()
            }

            val database = externalApiTestDirectory.get()
                .file("plugins/Kansokusha/kansokusha.duckdb")
                .asFile
            check(database.isFile) {
                "Kansokusha did not create its instance-local DuckDB file."
            }

            val packagedJar = paperShadowJar.get().archiveFile.get().asFile
            ZipFile(packagedJar).use { jar ->
                check(jar.getEntry("org/duckdb/DuckDBDriver.class") == null) {
                    "Packaged Kansokusha jar must not contain the DuckDB JDBC driver."
                }
                check(jar.entries().asSequence().none { it.name.startsWith("net/okocraft/box/") }) {
                    "Packaged Kansokusha jar must not contain Box classes."
                }
                check(jar.getEntry("languages/ja.properties") != null) {
                    "Packaged Kansokusha jar must contain the bundled Japanese language file."
                }
                val pluginMetadata = jar.getInputStream(
                    jar.getEntry("paper-plugin.yml")
                        ?: error("Packaged Kansokusha jar must contain paper-plugin.yml.")
                ).bufferedReader().use { it.readText() }
                check(pluginMetadata.lineSequence().any { it.trim() == "folia-supported: true" }) {
                    "Packaged Kansokusha jar must declare folia-supported: true."
                }
            }

            val libraryDirectory = externalApiTestDirectory.get()
                .dir("plugins/Kansokusha/libs")
                .asFile
            val duckDbJars = libraryDirectory.listFiles { file ->
                file.isFile &&
                    file.name.startsWith("duckdb_jdbc-") &&
                    file.name.endsWith(".jar")
            }?.toList().orEmpty()
            check(duckDbJars.size == 1) {
                "Expected one downloaded DuckDB JDBC artifact, found: " +
                    duckDbJars.joinToString { it.name }
            }

            URLClassLoader(
                arrayOf(duckDbJars.single().toURI().toURL()),
                ClassLoader.getPlatformClassLoader()
            ).use { loader ->
                val driver = loader
                    .loadClass("org.duckdb.DuckDBDriver")
                    .getDeclaredConstructor()
                    .newInstance() as java.sql.Driver
                driver.connect(
                    "jdbc:duckdb:" + database.absolutePath,
                    Properties()
                ).use { connection ->
                    connection.prepareStatement(
                        """
                        SELECT
                            count(*) AS event_count,
                            min(payload_generation) AS generation,
                            min(server) AS server_key,
                            min(hex(payload)) AS payload_hex
                        FROM events
                        WHERE event_type = ?
                        """.trimIndent()
                    ).use { statement ->
                        statement.setString(1, "fixture:custom_event")
                        statement.executeQuery().use { rows ->
                            check(rows.next()) {
                                "Packaged Paper smoke query returned no aggregate row."
                            }
                            check(rows.getInt("event_count") == 1) {
                                "Expected one flushed fixture event, found " +
                                    rows.getInt("event_count") + "."
                            }
                            check(rows.getInt("generation") == 1) {
                                "Persisted fixture generation did not match."
                            }
                            check(!rows.getString("server_key").isNullOrBlank()) {
                                "Persisted fixture server key was missing."
                            }
                            check(rows.getString("payload_hex") == "010203") {
                                "Persisted fixture payload did not match."
                            }
                        }
                    }
                }
            }
        }
    }

    named("check") {
        dependsOn(paperExternalApiIntegrationTest)
    }
}

tasks.processResources {
    // The loader downloads the same Configurate version that the plugin is compiled against.
    val configurateVersion = libs.versions.configurate.get()
    inputs.property("configurateVersion", configurateVersion)
    filesMatching("configurate-yaml-version.txt") {
        expand("version" to configurateVersion)
    }
}
