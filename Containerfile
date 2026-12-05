# Java 25.0.5.1+2 Temurin Noble; immutable multi-platform manifests.
FROM docker.io/library/eclipse-temurin:25-jdk-noble@sha256:e1a6ad3d4280bd8c0e501c240b51c85534caf2322a2ae9156fc64ed263f3892f AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle/ gradle/
COPY src/main/ src/main/
COPY scripts/local/HealthProbe.java /probe-src/HealthProbe.java
# Integration tests are run against PostgreSQL/OIDC separately. Assemble the
# identical Quarkus JVM fast-jar distribution, never a dev-mode application.
RUN chmod +x gradlew && ./gradlew --no-daemon clean assemble --console=plain && \
    javac --release 25 -d /probe /probe-src/HealthProbe.java

FROM docker.io/library/eclipse-temurin:25-jre-noble@sha256:22979b66470fe2b26bfe2716793388ddcc131cc6965772f1d0383c8154138fdd
RUN groupadd --gid 10001 billing && useradd --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin billing
WORKDIR /opt/billing
COPY --from=build --chown=10001:10001 /src/build/quarkus-app/ ./
COPY --from=build --chown=10001:10001 /probe/ /opt/billing-probe/
USER 10001:10001
ENV TZ=UTC
EXPOSE 8080 9000
HEALTHCHECK --interval=15s --timeout=5s --start-period=45s CMD ["java","-cp","/opt/billing-probe","HealthProbe","http://127.0.0.1:9000/q/health/ready"]
ENTRYPOINT ["java","-Djava.awt.headless=true","-jar","/opt/billing/quarkus-run.jar"]
