// Classes Java do MuPDF 1.28.5 (AGPL), usadas no desktop com native/windows/mupdf_java64.dll.
// No Android, as mesmas classes vêm do pacote oficial com.artifex.mupdf:fitz.
plugins { `java-library` }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-Xlint:none")
}
