# ==============================================================================
# XingShu Registry Server — Multi-Stage Production Dockerfile
# Builds from source with Maven + Eclipse Temurin JDK 25 LTS & Spring Boot 4 Layers
# ==============================================================================

FROM maven:3.9.9-eclipse-temurin-25-alpine AS builder
WORKDIR /workspace
COPY pom.xml ./
COPY starter/pom.xml ./starter/pom.xml
COPY server/pom.xml ./server/pom.xml
RUN mvn -B -q -pl server -am dependency:go-offline || true

COPY starter/src ./starter/src
COPY server/src ./server/src
RUN mvn -B clean package -pl server -am -DskipTests \
    && java -Djarmode=tools -jar /workspace/server/target/dwl-registry-*.jar extract --layers --launcher --destination /workspace/extracted

FROM eclipse-temurin:25-jre-alpine
ENV TZ=Asia/Shanghai \
    JAVA_OPTS="-Xms256m -Xmx512m -XX:MaxDirectMemorySize=256m -XX:+UseCompactObjectHeaders -XX:+UseG1GC -XX:MaxGCPauseMillis=100 --enable-native-access=ALL-UNNAMED"
WORKDIR /app

COPY --from=builder /workspace/extracted/dependencies/ ./
COPY --from=builder /workspace/extracted/spring-boot-loader/ ./
COPY --from=builder /workspace/extracted/snapshot-dependencies/ ./
COPY --from=builder /workspace/extracted/application/ ./

EXPOSE 9008 9009
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
