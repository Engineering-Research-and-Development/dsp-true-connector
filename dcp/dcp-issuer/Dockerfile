
FROM eclipse-temurin:21-jre-alpine

# Set working directory
WORKDIR /home/nobody

# Copy the executable JAR (note: Maven creates dcp-issuer-exec.jar due to classifier)
COPY target/dcp-issuer-exec.jar /home/nobody/dcp-issuer.jar

# Allow the non-root runtime user to persist the DCP keystore and its cross-process lock file.
RUN mkdir -p /home/nobody/data/dcp && chown -R 65534:65534 /home/nobody

# Expose the application port
EXPOSE 8084

USER 65534

# Run the application
ENTRYPOINT ["java", "-jar",  "/home/nobody/dcp-issuer.jar"]



