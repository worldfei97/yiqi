# syntax=docker/dockerfile:1

FROM gradle:8.9-jdk17 AS builder
WORKDIR /src

# Selective copy: omit androidApp/desktopApp/shared so Android SDK is not required
COPY settings.gradle.kts build.gradle.kts gradle.properties ./
COPY server ./server

RUN gradle :server:installDist --no-daemon --console=plain

FROM eclipse-temurin:17-jre-alpine AS runtime
WORKDIR /opt/yiqi-server

RUN addgroup -S yiqi && adduser -S -G yiqi yiqi \
    && mkdir -p /data \
    && chown -R yiqi:yiqi /data /opt/yiqi-server

COPY --from=builder --chown=yiqi:yiqi /src/server/build/install/yiqi-sync /opt/yiqi-server

ENV YIQI_HOST=0.0.0.0 \
    YIQI_PORT=8742 \
    YIQI_DATA_DIR=/data

VOLUME ["/data"]
EXPOSE 8742

USER yiqi

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
    CMD wget -q -O /dev/null "http://127.0.0.1:${YIQI_PORT:-8742}/health" || exit 1

ENTRYPOINT ["/opt/yiqi-server/bin/yiqi-sync"]
