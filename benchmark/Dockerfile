FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /src
COPY gradle gradle
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY harness harness
COPY platform platform
COPY virtual virtual
COPY scala-future scala-future
COPY zio zio
COPY kotlin-coroutines kotlin-coroutines
COPY runner runner
RUN chmod +x gradlew && ./gradlew --no-daemon :runner:installDist

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
COPY --from=build /src/runner/build/install/benchmark /app
ENTRYPOINT ["/app/bin/benchmark"]
