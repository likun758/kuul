# kuul in a container: the same single JAR, run as a non-root user.
#
#   ./mvnw package                       # builds kuul-boot/target/kuul.jar
#   docker build -t kuul .
#   docker run --rm -v kuul-data:/srv/kuul kuul init
#   docker run -d -p 127.0.0.1:8080:8080 -v kuul-data:/srv/kuul \
#       -e DEEPSEEK_API_KEY -e KUUL_API_KEYS kuul
#
# The workspace (.kuul/: config, profiles, memory, SQLite, audit log) lives in the volume.
# Secrets come only from the environment; nothing secret is baked into the image.
# The port is published on localhost only: Docker's published ports bypass host firewalls, so
# expose it beyond localhost only behind a TLS proxy or with server.tls enabled.
FROM eclipse-temurin:21-jre

RUN groupadd --system kuul && useradd --system --gid kuul --home-dir /srv/kuul kuul \
    && mkdir -p /opt/kuul /srv/kuul && chown kuul:kuul /srv/kuul

COPY --chown=root:root kuul-boot/target/kuul.jar /opt/kuul/kuul.jar

USER kuul
WORKDIR /srv/kuul
VOLUME /srv/kuul
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/opt/kuul/kuul.jar"]
CMD ["serve"]
