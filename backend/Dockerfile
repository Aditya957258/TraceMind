FROM tailscale/tailscale:stable@sha256:91b7c58cbce2f1273f1d76046892fcd45b8cdd5efe70a45c8ede53d041e89688 AS tailscale

FROM eclipse-temurin:25-jdk AS build
WORKDIR /app
RUN apt-get update \
    && apt-get install -y --no-install-recommends unzip \
    && rm -rf /var/lib/apt/lists/*
COPY . .
RUN chmod +x mvnw
RUN ./mvnw -DskipTests package
RUN javac --add-modules jdk.httpserver ReleaseMaintenanceServer.java

FROM eclipse-temurin:25-jre
WORKDIR /app

COPY --from=tailscale /usr/local/bin/tailscale /usr/local/bin/tailscale
COPY --from=tailscale /usr/local/bin/tailscaled /usr/local/bin/tailscaled
COPY --from=build /app/target/*.jar /app/app.jar
COPY docker-entrypoint.sh /app/docker-entrypoint.sh
COPY --from=build /app/ReleaseMaintenanceServer.class /app/ReleaseMaintenanceServer.class

RUN chmod +x /app/docker-entrypoint.sh

EXPOSE 8080
ENTRYPOINT ["/app/docker-entrypoint.sh"]
