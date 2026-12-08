FROM eclipse-temurin:17-jdk
WORKDIR /app
COPY . .
RUN chmod +x mvnw && ./mvnw -q -DskipTests package
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "target/trip-adaptive-platform-0.0.1-SNAPSHOT.jar"]
