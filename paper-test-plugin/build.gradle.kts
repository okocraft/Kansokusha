plugins {
    `java-library`
    alias(libs.plugins.jcommon)
}

jdk { release = 25 }

val paperClasses = rootProject.project(":kansokusha-paper").layout.buildDirectory.dir("classes/java/main")

dependencies {
    compileOnly(projects.kansokushaApi)
    // The plugin module has no plain jar (its plugin jar is the shadow jar): this fixture compiles against its classes.
    compileOnly(files(paperClasses).builtBy(":kansokusha-paper:compileJava"))
    compileOnly(libs.paper)
}
