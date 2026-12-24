FROM eclipse-temurin:17-jdk-jammy AS dev
WORKDIR /cc-java-sdk

FROM dev AS build
COPY gradlew build.gradle settings.gradle gradle.properties gradle.lockfile settings-gradle.lockfile ./
COPY gradle/ gradle/
COPY src/ src/
RUN sed -i 's/\r$//' gradlew && sh gradlew --no-daemon clean build shadowJar
