# -------------------------
# Stage 1: Build Stage
# -------------------------
FROM eclipse-temurin:17-jdk AS builder

WORKDIR /app

# Copy Maven wrapper and POM to cache dependencies
COPY pom.xml ./
COPY .mvn ./.mvn
COPY mvnw ./
RUN chmod +x mvnw

# Download dependencies (this layer is cached)
RUN ./mvnw dependency:go-offline -B

# Copy the actual source code
COPY src ./src

# Build the application skipping tests for speed
RUN ./mvnw clean package -DskipTests

# -------------------------
# Stage 2: Production Stage
# -------------------------
FROM eclipse-temurin:17-jre

WORKDIR /app

# Run as non-root user for security (Debian syntax)
RUN groupadd -r spring && useradd -r -g spring spring
USER spring:spring

# Copy only the compiled JAR from the builder stage
COPY --from=builder /app/target/*.jar app.jar

# Expose port
EXPOSE 8080

# Production optimal JVM arguments
ENTRYPOINT ["java", "-XX:+UseG1GC", "-XX:MaxRAMPercentage=75.0", "-jar", "app.jar"]
