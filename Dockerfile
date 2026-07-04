# --- Build stage ---
# Uses the Maven image directly rather than the mvnw wrapper, since the wrapper's
# binary jar isn't something we hand-write - run `mvn -N io.takari:maven:wrapper`
# locally once if you prefer committing the wrapper instead.
FROM maven:3.9.9-eclipse-temurin-21-alpine AS build
WORKDIR /app
COPY pom.xml ./
RUN mvn dependency:go-offline -B
COPY src ./src
RUN mvn clean package -DskipTests -B

# --- Runtime stage ---
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S nexushr && adduser -S nexushr -G nexushr
COPY --from=build /app/target/*.jar app.jar
USER nexushr
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=40s --retries=3 \
  CMD wget --quiet --tries=1 --spider http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-jar", "app.jar"]
