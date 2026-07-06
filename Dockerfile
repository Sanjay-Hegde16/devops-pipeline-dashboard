# --- Stage 1: Build Stage ---
FROM maven:3.8.5-openjdk-17-slim AS build
WORKDIR /app

# Cache dependencies
COPY pom.xml .
RUN mvn dependency:go-offline -B

# Compile and package jar
COPY src ./src
RUN mvn package -DskipTests -B

# --- Stage 2: Runtime Stage ---
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

# Add a non-root user for security
RUN addgroup -S spring && adduser -S spring -G spring
USER spring:spring

# Copy built JAR from Build stage
COPY --from=build /app/target/devops-dashboard-0.0.1-SNAPSHOT.jar app.jar

# Application configuration ports
EXPOSE 8085

# Execute Spring Boot jar
ENTRYPOINT ["java", "-jar", "app.jar"]
