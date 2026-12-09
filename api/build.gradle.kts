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
    compileOnlyApi(libs.adventure.key)
    compileOnlyApi(libs.annotations)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.adventure.key)
}
