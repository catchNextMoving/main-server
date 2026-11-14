FROM eclipse-temurin:25-jre-jammy

RUN groupadd --gid 10001 weasel \
    && useradd --uid 10001 --gid weasel --shell /usr/sbin/nologin --create-home weasel

WORKDIR /app

ARG JAR_FILE
COPY --chown=10001:10001 ${JAR_FILE} /app/application.jar

ENV SPRING_PROFILES_ACTIVE=prod

USER 10001:10001

ENTRYPOINT ["java", "-jar", "/app/application.jar"]
