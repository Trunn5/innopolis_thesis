plugins {
    application
    java
}

dependencies {
    implementation(project(":harness"))
    implementation(project(":platform"))
}

application {
    applicationName = "benchmark"
    mainClass.set("com.innopolis.thesis.benchmark.Main")
    applicationDefaultJvmArgs = listOf("-XX:MaxRAMPercentage=75.0")
}
