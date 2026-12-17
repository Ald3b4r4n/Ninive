// AGP 9 traz Kotlin integrado para o módulo Android; o KGP do classpath atende
// os módulos JVM (core e desktop) e mantém todos no mesmo compilador.
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.multiplatform) apply false
}

// Versão única do projeto (Windows e Android). Sobrescreva com -Pninive.version=1.2.3
val niniveVersion: String = providers.gradleProperty("ninive.version").get()
allprojects {
    extra["niniveVersion"] = niniveVersion
}
