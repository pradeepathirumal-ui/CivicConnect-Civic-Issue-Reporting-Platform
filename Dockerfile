# Multi-stage Docker build for Spring Boot auth-service on Render
FROM maven:3.9.6-eclipse-temurin-21-alpine AS build
WORKDIR /app/backend

# Copy backend files
COPY backend /app/backend

# Package active auth-service
RUN mvn clean package -DskipTests -f /app/backend/auth-service/pom.xml

# Runtime stage
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Copy executable jar from build stage
COPY --from=build /app/backend/auth-service/target/auth-service.jar app.jar

ENV PORT=8080
ENV JAVA_TOOL_OPTIONS="-Xmx384m"
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
