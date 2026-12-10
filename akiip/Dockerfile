# syntax=docker/dockerfile:1.7
# Day 30: one Dockerfile for every Spring Boot service. Build one with:
#   docker build --build-arg MODULE=query-service -t akiip/query-service .
#   docker build --build-arg MODULE=gateway-service --target gateway -t akiip/gateway-service .   (+ the web app)
# docker compose --profile apps builds all of them (deploy/docker-compose/docker-compose.yml).

ARG JAVA_VERSION=21

# --- 1. Compile and package the module (and the modules it needs), tests are CI's job ---------------------------
FROM maven:3.9-eclipse-temurin-${JAVA_VERSION} AS build
ARG MODULE
WORKDIR /src
# poms first: the dependency download is cached until a pom changes
COPY pom.xml ./
COPY platform-commons/pom.xml platform-commons/
COPY domain-model/pom.xml domain-model/
COPY query-service/pom.xml query-service/
COPY ingestion-service/pom.xml ingestion-service/
COPY llm-gateway-service/pom.xml llm-gateway-service/
COPY incident-intelligence-service/pom.xml incident-intelligence-service/
COPY tool-execution-service/pom.xml tool-execution-service/
COPY admin-service/pom.xml admin-service/
COPY gateway-service/pom.xml gateway-service/
COPY mcp-servers/ops-mcp-server/pom.xml mcp-servers/ops-mcp-server/
COPY evaluation/retrieval-eval/pom.xml evaluation/retrieval-eval/
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -pl ${MODULE} -am dependency:go-offline -DskipTests || true
COPY . .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -pl ${MODULE} -am package -DskipTests
# Spring Boot layers: dependencies change rarely, the application often, so they become separate image layers
RUN jar=$(ls ${MODULE}/target/*.jar | grep -v -e '-sources' -e '-javadoc' -e '-plain' | head -1) \
 && java -Djarmode=tools -jar "$jar" extract --layers --launcher --destination /layers \
 && mkdir -p /layers/dependencies /layers/spring-boot-loader /layers/snapshot-dependencies /layers/application

# --- 2. The web app (only the gateway image uses it) -------------------------------------------------------------
FROM node:22-alpine AS web
WORKDIR /web
COPY web-app/package.json web-app/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY web-app/ ./
RUN npm run build

# --- 3. Runtime: JRE only, non-root, container-aware memory -------------------------------------------------------
FROM eclipse-temurin:${JAVA_VERSION}-jre AS service
RUN groupadd --system akiip && useradd --system --gid akiip --home /app akiip
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER akiip
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]

FROM service AS gateway
COPY --from=web /web/dist /app/web-app/dist
ENV AKIIP_EDGE_WEBAPPDIR=/app/web-app/dist
