FROM maven:3.9.12-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
COPY main-application/pom.xml main-application/pom.xml
COPY legacy-soap-service/pom.xml legacy-soap-service/pom.xml
COPY legacy-soap-service/src/main legacy-soap-service/src/main
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -pl legacy-soap-service -am package -DskipTests

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/legacy-soap-service/target/legacy-soap-service-0.1.0-SNAPSHOT-exec.jar application.jar
USER 10001
ENTRYPOINT ["java", "-jar", "/app/application.jar"]
CMD ["--server.port=8081", "--server.address=0.0.0.0"]
