
FROM eclipse-temurin:17-jre-jammy

ENV TZ=Asia/Shanghai
ENV JAVA_OPTS=""
ENV PARAMS=""

RUN ln -snf /usr/share/zoneinfo/$TZ /etc/localtime \
    && echo $TZ > /etc/timezone

WORKDIR /app

COPY target/big-market-app.jar /app/big-market-app.jar

EXPOSE 8091

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/big-market-app.jar $PARAMS"]