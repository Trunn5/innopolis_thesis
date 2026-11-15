subprojects {
    repositories {
        mavenCentral()
    }

    plugins.withId("java") {
        tasks.withType<JavaCompile>().configureEach {
            options.release.set(21)
        }
    }
}
