FROM eclipse-temurin:25-jdk AS build
WORKDIR /app
COPY gradlew gradlew.bat settings.gradle build.gradle ./
COPY gradle gradle
RUN chmod +x gradlew && ./gradlew --no-daemon dependencies > /dev/null 2>&1 || true
COPY src src
RUN ./gradlew --no-daemon bootJar -x test && cp build/libs/*.jar app.jar

FROM eclipse-temurin:25-jre
ENV TZ=Asia/Seoul \
    PORT=8090 \
    PG_DB_PATH=/data/fakepay
WORKDIR /app
COPY --from=build /app/app.jar app.jar
VOLUME /data
EXPOSE 8090
ENTRYPOINT ["java", "-jar", "app.jar"]
