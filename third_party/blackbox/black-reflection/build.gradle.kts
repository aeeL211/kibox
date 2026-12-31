plugins {
    id("java-library")
}

// Annotation definitions and the reflective runtime. Both modules are plain
// JVM libraries built by the same JDK 21 toolchain as the Android modules, so a
// contributor never needs a second compiler.
java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    // Warnings stay visible in the build log; they are not fatal so a new
    // javac check cannot block a release.
    options.compilerArgs.add("-Xlint:all")
}
