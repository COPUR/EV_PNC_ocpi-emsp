FROM eclipse-temurin:25-jre-alpine

WORKDIR /app

ARG JAR_FILE=build/libs/ocpi-emsp-*.jar
COPY ${JAR_FILE} /app/app.jar

USER 10001

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
