# Build stage: compile and collect runtime dependencies.
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q -DskipTests package

# Runtime stage: a single container running ZooKeeper, the Accumulo manager and a tablet server
# (via the embedded cluster), plus the Clearance API.
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /src/target/clearance.jar /app/clearance.jar
COPY --from=build /src/target/lib /app/lib
EXPOSE 8080
ENTRYPOINT ["java", "-Xmx2g", "-cp", "/app/clearance.jar:/app/lib/*", "com.nurullokh.clearance.App"]
CMD ["dev", "--records", "100000", "--threads", "4", "--port", "8080"]
