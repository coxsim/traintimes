FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY . .
RUN ./gradlew --no-daemon :shared:jvmTest :server:test :server:installDist
FROM eclipse-temurin:21-jre
COPY --from=build /app/server/build/install/server /opt/commute
USER 10001
ENTRYPOINT ["/opt/commute/bin/server"]
