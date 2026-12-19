FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src src
RUN mvn -B -ntp -DskipTests package
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 pulse && mkdir -p /app/data && chown -R pulse /app
WORKDIR /app
COPY --from=build /app/target/pulse-gateway-1.0.0.jar app.jar
USER 10001
EXPOSE 8091
ENTRYPOINT ["java","-jar","app.jar"]
