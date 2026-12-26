# Multi-stage Dockerfile for Tomato Live Spring Boot 3 Backend (Java 17)

FROM eclipse-temurin:17-jdk-alpine AS build
WORKDIR /app

# Install curl and unzip needed by the Maven Wrapper script on Alpine Linux
RUN apk add --no-cache curl unzip

# Copy Maven Wrapper and pom.xml first to leverage Docker layer caching
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw
RUN ./mvnw -B dependency:go-offline

# Copy source code and package the executable JAR
COPY src/ src/
RUN ./mvnw -B clean package -DskipTests

FROM eclipse-temurin:17-jre-alpine AS runtime
WORKDIR /app

# Run as a non-root user for better container security
RUN addgroup -S tomatolive && adduser -S tomatolive -G tomatolive
USER tomatolive

COPY --from=build /app/target/tomato-live-backend.jar /app/app.jar

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
