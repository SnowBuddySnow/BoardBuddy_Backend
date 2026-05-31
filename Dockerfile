FROM eclipse-temurin:17-jdk-jammy AS build

WORKDIR /workspace

COPY gradlew settings.gradle build.gradle ./
COPY gradle ./gradle
RUN chmod +x gradlew && ./gradlew --no-daemon dependencies

COPY src ./src
RUN ./gradlew --no-daemon bootJar -x test

FROM eclipse-temurin:17-jre-jammy

RUN groupadd --system boardbuddy \
    && useradd --system --gid boardbuddy --home-dir /app --shell /usr/sbin/nologin boardbuddy

WORKDIR /app

COPY --from=build /workspace/build/libs/*.jar /app/app.jar

RUN chown -R boardbuddy:boardbuddy /app

USER boardbuddy

ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+UseContainerSupport"

EXPOSE 8080

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
