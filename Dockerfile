FROM eclipse-temurin:23-jdk

WORKDIR /app
COPY . .

RUN mkdir -p out && javac -d out $(find src/main/java -name "*.java")

ENV PORT=8080
EXPOSE 8080

CMD ["java", "-cp", "out", "com.suraj.taskmanager.App"]
