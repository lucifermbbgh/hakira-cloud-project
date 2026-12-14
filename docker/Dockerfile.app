FROM eclipse-temurin:17-jre

ARG JAR_FILE
LABEL org.opencontainers.image.title="hakira-cloud-project"

ENV TZ=Asia/Shanghai
ENV JAVA_OPTS=""

WORKDIR /app
COPY ${JAR_FILE} /app/app.jar

EXPOSE 8080
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
