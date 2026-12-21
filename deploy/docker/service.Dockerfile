# One image per service: docker build -f deploy/docker/service.Dockerfile --build-arg MODULE=booking-api -t blaugrana/booking-api .
FROM eclipse-temurin:25-jdk AS build
ARG MODULE
WORKDIR /src
COPY . .
RUN chmod +x mvnw && ./mvnw -q -B -DskipTests -pl ${MODULE} -am package && cp ${MODULE}/target/*-SNAPSHOT.jar /app.jar

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app
USER 10001
COPY --from=build /app.jar /app.jar
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70"
ENTRYPOINT ["java", "-jar", "/app.jar"]
