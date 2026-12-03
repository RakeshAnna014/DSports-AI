# syntax=docker/dockerfile:1
# Production image of the Java backend. Build context: backend/.
# Build stage: compile and package every module (tests run in CI, not here).
FROM maven:3.9-eclipse-temurin-21-alpine AS build
WORKDIR /build

# POM files first so the dependency layer is cached until a POM changes. Keep this list equal to <modules> in pom.xml.
COPY pom.xml .
COPY shared/pom.xml shared/pom.xml
COPY identity/pom.xml identity/pom.xml
COPY catalog/pom.xml catalog/pom.xml
COPY inventory/pom.xml inventory/pom.xml
COPY pricing/pom.xml pricing/pom.xml
COPY cart/pom.xml cart/pom.xml
COPY order/pom.xml order/pom.xml
COPY payment/pom.xml payment/pom.xml
COPY billing/pom.xml billing/pom.xml
COPY returns/pom.xml returns/pom.xml
COPY support/pom.xml support/pom.xml
COPY ground/pom.xml ground/pom.xml
COPY cricket/pom.xml cricket/pom.xml
COPY review/pom.xml review/pom.xml
COPY shipment/pom.xml shipment/pom.xml
COPY franchise/pom.xml franchise/pom.xml
COPY notification/pom.xml notification/pom.xml
COPY admin/pom.xml admin/pom.xml
COPY ai/pom.xml ai/pom.xml
COPY wishlist/pom.xml wishlist/pom.xml
COPY bootstrap/pom.xml bootstrap/pom.xml
RUN mvn -B -ntp dependency:go-offline -pl bootstrap -am -q

COPY . .
RUN mvn -B -ntp package -DskipTests -pl bootstrap -am

# Run stage: JRE only, non-root, no build tools.
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S dsports && adduser -S dsports -G dsports
COPY --from=build /build/bootstrap/target/dsports-bootstrap-*.jar app.jar
USER dsports
EXPOSE 8080

# Sized from the container's memory limit (Cloud Run), not the host's. No secret is baked in: every credential arrives as an environment variable.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError" SPRING_PROFILES_ACTIVE=prod
HEALTHCHECK --interval=30s --timeout=3s --start-period=60s CMD wget -qO- http://127.0.0.1:8080/actuator/health/readiness | grep -q UP || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]
