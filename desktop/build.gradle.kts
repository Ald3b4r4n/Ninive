import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
}

val niniveVersion = rootProject.extra["niniveVersion"] as String

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// Interface Compose compartilhada com o Android (mesmo código-fonte).
sourceSets["main"].kotlin.srcDir("../ui/src/main/kotlin")

dependencies {
    implementation(project(":core"))
    implementation(project(":fitz"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.onnxruntime.jvm)
}

// Versão do app gerada a partir do Gradle.
val generateVersion = tasks.register("generateVersion") {
    val out = layout.buildDirectory.dir("generated/version")
    val v = niniveVersion
    inputs.property("version", v)
    outputs.dir(out)
    doLast {
        val f = out.get().file("app/ninive/desktop/BuildInfo.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package app.ninive.desktop\n\nobject BuildInfo {\n    const val VERSION = \"$v\"\n}\n")
    }
}
sourceSets["main"].kotlin.srcDir(generateVersion)

// Bibliotecas nativas (native/windows) vão para app\resources da instalação.
val buildBrowser = tasks.register<Exec>("buildBrowser") {
    inputs.dir("browser")
    inputs.file(rootProject.file("android/src/main/assets/ad-filter.js"))
    inputs.file(rootProject.file("android/src/main/assets/nozomanu.js"))
    inputs.file(rootProject.file("android/src/main/assets/online-reader.js"))
    outputs.dir(layout.buildDirectory.dir("browser/out"))
    commandLine("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", file("browser/build.ps1"))
}
tasks.withType<JavaExec>().configureEach {
    if (name == "run") {
        dependsOn(buildBrowser)
        systemProperty("ninive.browser", file("build/browser/out").absolutePath)
    }
}
val stageNatives = tasks.register<Sync>("stageNatives") {
    from(buildBrowser)
    from(rootProject.file("native/windows")) { include("*.dll") }
    into(layout.buildDirectory.dir("natives/windows-x64"))
}
afterEvaluate { tasks.named("prepareAppResources") { dependsOn(stageNatives) } }

val formats = listOf(
    "pdf" to "Documento PDF", "xps" to "Documento XPS", "oxps" to "Documento XPS", "djvu" to "Documento DjVu", "epub" to "Livro EPUB", "mobi" to "Livro Kindle",
    "azw" to "Livro Kindle", "azw3" to "Livro Kindle", "kfx" to "Livro Kindle", "fb2" to "Livro FB2", "iba" to "Livro do iBooks Author",
    "cbz" to "Quadrinho", "cbr" to "Quadrinho", "cb7" to "Quadrinho", "cbt" to "Quadrinho",
)

compose.desktop {
    application {
        mainClass = "app.ninive.desktop.MainKt"
        jvmArgs += listOf(
            "-Xms96m", "-Xmx2g", "-XX:+UseG1GC", "-XX:MinHeapFreeRatio=15", "-XX:MaxHeapFreeRatio=30", "-Dfile.encoding=UTF-8", "-Dsun.stdout.encoding=UTF-8",
            "-Djava.library.path=\$APPDIR/resources",
        )

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "Ninive"
            packageVersion = niniveVersion
            // Só ASCII: o jpackage grava a descrição no .exe sem UTF-8.
            description = "Ninive reader and library"
            vendor = "Antonio Rafael"
            copyright = "Copyright 2026 Antonio Rafael. AGPL-3.0-or-later."
            licenseFile.set(rootProject.file("LICENSE"))
            appResourcesRootDir.set(layout.buildDirectory.dir("natives"))
            modules("java.naming", "jdk.unsupported", "java.net.http", "java.prefs", "java.management", "java.xml", "java.sql", "java.logging", "jdk.crypto.ec", "jdk.charsets")

            windows {
                iconFile.set(rootProject.file("art/ninive.ico"))
                menuGroup = "Ninive"
                menu = true
                shortcut = true
                dirChooser = true
                perUserInstall = true
                // Fixo para que novas versões atualizem a instalação existente.
                upgradeUuid = "b6b0a3f4-6f0e-4c53-9d3b-7e1c2f9a8d10"
                for ((ext, label) in formats) fileAssociation("application/x-ninive-$ext", ext, label, rootProject.file("art/ninive.ico"))
            }
        }
    }
}

// Capturas das telas reais para revisão visual e README (não entram no pacote).
tasks.register<JavaExec>("screenshots") {
    group = "verification"
    classpath = sourceSets["test"].runtimeClasspath
    workingDir = rootProject.projectDir
    mainClass.set("app.ninive.desktop.ScreenshotsKt")
    jvmArgs("-Djava.library.path=${rootProject.file("native/windows").absolutePath}", "-Dninive.samples=${rootProject.file(".work/samples").absolutePath}", "-Xmx3g", "-Dfile.encoding=UTF-8")
    args(providers.gradleProperty("shotsDir").orElse(rootProject.file(".work/shots").absolutePath).get())
}

// Usa os gestos do leitor na interface real (toque e mouse) e confere para onde a página foi.
tasks.register<JavaExec>("gestures") {
    group = "verification"
    classpath = sourceSets["test"].runtimeClasspath
    workingDir = rootProject.projectDir
    mainClass.set("app.ninive.desktop.GesturesKt")
    jvmArgs("-Djava.library.path=${rootProject.file("native/windows").absolutePath}", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8")
    args(rootProject.file(".work/gestos").absolutePath)
}

// Testa leitura quadro a quadro e magnificação de balões em CBZ na interface real.
tasks.register<JavaExec>("comicGestures") {
    group = "verification"
    classpath = sourceSets["test"].runtimeClasspath
    workingDir = rootProject.projectDir
    mainClass.set("app.ninive.desktop.ComicGesturesKt")
    jvmArgs("-Djava.library.path=${rootProject.file("native/windows").absolutePath}", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8")
    val outDir = providers.gradleProperty("comicOut").orElse(rootProject.file(".work/comic-gestos").absolutePath).get()
    val strip = providers.gradleProperty("comicStrip").orElse("").get()
    args(outDir, strip)
}
