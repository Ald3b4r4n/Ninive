import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    alias(libs.plugins.kotlin.serialization)
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    // As classes do MuPDF vêm de cada app (módulo fitz no desktop, AAR no Android).
    compileOnly(project(":fitz"))
    implementation(libs.commons.compress)
    implementation(libs.xz)
    implementation(libs.junrar)
    implementation(libs.poi)
    implementation(libs.poi.scratchpad)
    testImplementation(project(":fitz"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}

tasks.test {
    val natives = rootProject.file("native/windows").absolutePath
    systemProperty("java.library.path", natives)
    systemProperty("ninive.samples", providers.gradleProperty("ninive.samples").orElse(rootProject.file(".work/samples").absolutePath).get())
    providers.gradleProperty("ninive.auditCbz").orNull?.let { systemProperty("ninive.auditCbz", it) }
    providers.gradleProperty("ninive.auditOut").orNull?.let { systemProperty("ninive.auditOut", it) }
    maxHeapSize = "2g"
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
