# ---------- build ----------
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app

# Dependencies first, so code changes do not re-download the world.
COPY pom.xml .
RUN mvn -B dependency:go-offline

COPY src ./src
RUN mvn -B package -DskipTests

# ---------- runtime ----------
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

RUN addgroup -S spring && adduser -S spring -G spring
USER spring:spring

COPY --from=build /app/target/devops-dashboard-0.0.1-SNAPSHOT.jar app.jar

EXPOSE 8085

HEALTHCHECK --interval=20s --timeout=4s --start-period=40s --retries=3 \
    CMD wget -qO- http://127.0.0.1:8085/healthz || exit 1

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "app.jar"]
