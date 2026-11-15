plugins {
    application
    java
}

dependencies {
    implementation(project(":harness"))
    implementation(project(":platform"))
    implementation(project(":virtual"))
}

application {
    applicationName = "benchmark"
    mainClass.set("com.innopolis.thesis.benchmark.Main")
    applicationDefaultJvmArgs = listOf("-XX:MaxRAMPercentage=75.0")
}
