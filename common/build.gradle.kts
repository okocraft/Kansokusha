plugins {
    `java-library`
    alias(libs.plugins.jcommon)
}

jdk { release = 25 }

tests {
    junit(libs.junit.bom)
    mockito(libs.mockito)
}

dependencies {
    api(projects.kansokushaApi)

    compileOnlyApi(libs.adventure.api)
    compileOnlyApi(libs.annotations)
    compileOnlyApi(libs.configurate.yaml)
    compileOnly(libs.duckdb.jdbc)

    implementation(libs.mcmsgdef)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.adventure.api)
    testImplementation(libs.adventure.key)
    testImplementation(libs.adventure.minimessage)
    testImplementation(libs.configurate.yaml)
    testImplementation(libs.duckdb.jdbc)
}

tasks.processResources {
    val duckdbVersion = libs.versions.duckdb.get()
    inputs.property("duckdbVersion", duckdbVersion)

    filesMatching("META-INF/kansokusha/dependencies.properties") {
        expand("duckdbVersion" to duckdbVersion)
    }
}

// Provide Japanese translations to common-module tests independently of the platform resource merge.
tasks.processTestResources {
    from("src/main/languages") {
        into("languages")
    }
}
