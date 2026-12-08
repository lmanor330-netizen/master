# syntax=docker/dockerfile:1
#
# FleetPro backend: multi-stage build for Render (or any Docker host).
#   Stage 1 builds the jar with Maven + JDK 21.
#   Stage 2 runs it on a small JRE 21 image as a non-root user.
#
# Build context is this directory (backend/). No secrets are used at build time:
# every credential is supplied as an environment variable when the container runs.

############################
# Stage 1: build
############################
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace

# Resolve dependencies first so this layer is cached until pom.xml changes.
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline

COPY src ./src
# Tests run in CI / locally with `mvn verify`; skipping them here keeps Render builds short.
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -DskipTests package \
    && cp target/fleetpro-backend-*.jar /workspace/app.jar

# Split the jar into layers: dependencies change rarely, application code changes often.
RUN java -Djarmode=tools -jar /workspace/app.jar extract --layers --launcher --destination /workspace/extracted

############################
# Stage 2: runtime
############################
FROM eclipse-temurin:21-jre-alpine AS runtime

RUN addgroup -S fleetpro && adduser -S -G fleetpro -H -s /sbin/nologin fleetpro
WORKDIR /app

COPY --from=build --chown=fleetpro:fleetpro /workspace/extracted/dependencies/ ./
COPY --from=build --chown=fleetpro:fleetpro /workspace/extracted/spring-boot-loader/ ./
COPY --from=build --chown=fleetpro:fleetpro /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=fleetpro:fleetpro /workspace/extracted/application/ ./

USER fleetpro

# JVM tuned for a 512 MB container (Render free instance, low CPU share):
#   heap capped at 60% of the container limit, leaving room for metaspace, code cache and threads;
#   Serial GC has the smallest footprint on one CPU; C1-only JIT starts faster and uses less memory;
#   exit on OOM so Render restarts the instance instead of leaving it hung.
# Override any of these by setting JAVA_OPTS on the service.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=60 -XX:InitialRAMPercentage=20 \
-XX:+UseSerialGC -XX:TieredStopAtLevel=1 \
-XX:MaxMetaspaceSize=128m -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=32m -Xss512k \
-XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom -Dfile.encoding=UTF-8"

# Render sets PORT (default 10000); the app falls back to 8080 locally.
ENV PORT=8080
EXPOSE 8080

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
