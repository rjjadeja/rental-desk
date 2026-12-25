# API image. The frontend has its own Dockerfile in frontend/.
FROM maven:3.9-eclipse-temurin-21-alpine AS build
WORKDIR /build
COPY backend/.mvn .mvn
COPY backend/pom.xml .
RUN mvn -q -B dependency:go-offline
COPY backend/lombok.config .
COPY backend/src src
# Formatting, style and tests run in the pipeline before the image is built.
RUN mvn -q -B package -DskipTests -Dspotless.check.skip -Dcheckstyle.skip -Djacoco.skip \
    && java -Djarmode=tools -jar target/rental-desk.jar extract --layers --destination layers

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S app && adduser -S -G app app
WORKDIR /app
# The layers that change least come first, so that a new version only replaces the last one.
COPY --from=build /build/layers/dependencies/ ./
COPY --from=build /build/layers/spring-boot-loader/ ./
COPY --from=build /build/layers/snapshot-dependencies/ ./
COPY --from=build /build/layers/application/ ./
USER app
# For a container with 512 MB: one thread for garbage collection, small stacks and a small code cache.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:ReservedCodeCacheSize=48m -Xss512k -XX:+ExitOnOutOfMemoryError"
ENV PORT=8080
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
    CMD wget -q -O /dev/null "http://127.0.0.1:${PORT}/health" || exit 1
ENTRYPOINT ["java", "-jar", "rental-desk.jar"]
