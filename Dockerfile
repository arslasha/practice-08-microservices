ARG ARTIFACTS=source
FROM maven:3.9-eclipse-temurin-21-alpine AS source
WORKDIR /work
COPY . .
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp package

FROM scratch AS local
COPY . /work
FROM ${ARTIFACTS} AS artifacts

FROM eclipse-temurin:21-jre-alpine
ARG MODULE
COPY --from=artifacts /work/${MODULE}/target/app.jar /service.jar
COPY settings /settings
ENTRYPOINT ["java","-XX:+UseSerialGC","-XX:ActiveProcessorCount=2","-Xmx150m","-Xss512k","-jar","/service.jar"]
