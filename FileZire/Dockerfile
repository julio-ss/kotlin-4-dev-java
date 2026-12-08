# syntax=docker/dockerfile:1
# Servidor FileZire. Build:  docker build -t filezire-server .
FROM eclipse-temurin:17-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle gradle
COPY shared shared
COPY server server
# o cliente não entra na imagem, mas o settings.gradle.kts o inclui: cria um módulo vazio
RUN mkdir -p client && printf 'plugins { base }\n' > client/build.gradle.kts \
 && chmod +x gradlew && ./gradlew --no-daemon :server:installDist

FROM eclipse-temurin:17-jre
RUN useradd --system --uid 10001 filezire && mkdir -p /data && chown filezire /data
COPY --from=build /src/server/build/install/server /opt/filezire
USER filezire
ENV FILEZIRE_STORAGE_DIR=/data \
    JAVA_OPTS="-XX:MaxRAMPercentage=75"
VOLUME /data
EXPOSE 8080 8443
ENTRYPOINT ["/opt/filezire/bin/server"]
