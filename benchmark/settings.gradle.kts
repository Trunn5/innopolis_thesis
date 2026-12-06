plugins {
    // Downloads JDK 21 for the toolchain if it is not installed locally.
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.8.0"
}

rootProject.name = "benchmark"
