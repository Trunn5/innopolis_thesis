plugins {
    scala
}

dependencies {
    implementation(project(":harness"))
    implementation("org.scala-lang:scala3-library_3:3.3.4")
}

tasks.withType<ScalaCompile>().configureEach {
    scalaCompileOptions.additionalParameters.add("-release:21")
}
