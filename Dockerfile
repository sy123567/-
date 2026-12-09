FROM eclipse-temurin:17-jdk
WORKDIR /app
# app 容器的 healthcheck 用 curl 探 /actuator/health，基础镜像里没有 curl，先装上。
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
COPY . .
RUN chmod +x mvnw && ./mvnw -q -DskipTests package
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "target/trip-adaptive-platform-0.0.1-SNAPSHOT.jar"]
