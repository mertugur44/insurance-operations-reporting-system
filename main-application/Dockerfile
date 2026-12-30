FROM maven:3.9.12-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
COPY main-application/pom.xml main-application/pom.xml
COPY legacy-soap-service/pom.xml legacy-soap-service/pom.xml
COPY legacy-soap-service/src/main legacy-soap-service/src/main
COPY main-application/src/main main-application/src/main
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -pl main-application -am package -DskipTests

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/main-application/target/main-application-0.1.0-SNAPSHOT.jar application.jar
USER 10001
ENTRYPOINT ["java", "-jar", "/app/application.jar"]
CMD ["--serve", "--server.address=0.0.0.0"]
