plugins {
    scala
}

dependencies {
    implementation(project(":harness"))
    implementation("org.scala-lang:scala3-library_3:3.3.4")
    implementation("dev.zio:zio_3:2.1.16")
}

tasks.withType<ScalaCompile>().configureEach {
    scalaCompileOptions.additionalParameters.add("-release:21")
}
