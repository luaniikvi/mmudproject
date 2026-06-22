# ============================================================================
# Runtime-only Docker image for Payment Gateway services
# Uses prebuilt JARs from build context — no build tools needed
# ============================================================================
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

ARG SERVICE_NAME
COPY build/prebuilt/${SERVICE_NAME}.jar app.jar

# Create non-root user
RUN addgroup -S payment && adduser -S payment -G payment
USER payment

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
