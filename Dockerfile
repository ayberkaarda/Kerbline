FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties *.lockfile ./
COPY gradle gradle
COPY domain domain
COPY geo geo
COPY planning planning
COPY server server
COPY simulator simulator
RUN --mount=type=cache,target=/root/.gradle,sharing=locked ./gradlew --no-daemon --console=plain :server:bootJar \
    && java -Djarmode=tools -jar server/build/libs/server-*.jar extract --layers --launcher --destination /layers

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 kerbline
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER 10001
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "org.springframework.boot.loader.launch.JarLauncher"]
