plugins {
    `java-library`
    alias(libs.plugins.jcommon)
}

jdk { release = 25 }

dependencies {
    compileOnly(projects.kansokushaApi)
    compileOnly(libs.adventure.key)
    compileOnly(libs.velocity)
}
