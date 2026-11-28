FROM eclipse-temurin:25.0.5.1_2-jdk AS build

WORKDIR /workspace

COPY gradlew settings.gradle build.gradle ./
COPY gradle ./gradle
RUN chmod +x gradlew && ./gradlew --no-daemon dependencies

COPY src ./src
RUN ./gradlew --no-daemon bootJar -x test

FROM eclipse-temurin:25.0.5.1_2-jre

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

RUN groupadd --system boardbuddy \
    && useradd --system --gid boardbuddy --home-dir /app --shell /usr/sbin/nologin boardbuddy

WORKDIR /app

COPY --from=build /workspace/build/libs/*.jar /app/app.jar

RUN mkdir -p /var/log/boardbuddy \
    && chown -R boardbuddy:boardbuddy /app /var/log/boardbuddy

USER boardbuddy

ENV TZ=Asia/Seoul
ENV JAVA_OPTS="-Duser.timezone=Asia/Seoul -XX:MaxRAMPercentage=75 -XX:+UseContainerSupport --enable-native-access=ALL-UNNAMED"

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=45s --retries=5 \
  CMD curl -fsS http://localhost:8080/actuator/health | grep -q '"status":"UP"' || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
