# Builds and tests for Linux x64. From the project folder:
#   docker build -f packaging/linux.Dockerfile --output type=local,dest=target/linux .
# leaves target/linux/semantic (native) and target/linux/semantic-jvm/bin/semantic (with its own Java runtime).
FROM maven:3.9-eclipse-temurin-25 AS jar
WORKDIR /src
COPY pom.xml .
COPY core/pom.xml core/
COPY pdf/pom.xml pdf/
COPY cli/pom.xml cli/
RUN mvn -q -B dependency:go-offline || true
COPY . .
RUN mvn -B clean verify && apt-get update -qq && apt-get install -qq -y binutils >/dev/null \
 && mkdir /in && cp target/semantic.jar /in/ \
 && jpackage --type app-image --name semantic --input /in --main-jar semantic.jar --dest /image \
      --add-modules java.base,java.desktop,java.logging,java.xml,jdk.unsupported \
      --jlink-options '--strip-debug --no-header-files --no-man-pages --compress zip-6' \
      --java-options '--enable-native-access=ALL-UNNAMED' --java-options '-XX:TieredStopAtLevel=1' \
      --java-options '-XX:+UseSerialGC'

FROM ghcr.io/graalvm/native-image-community:25 AS native
COPY --from=jar /src/target/semantic.jar /semantic.jar
RUN native-image --no-fallback --enable-native-access=ALL-UNNAMED -H:+UnlockExperimentalVMOptions -H:+ForeignAPISupport \
      -H:+AddAllCharsets -march=compatibility -jar /semantic.jar -o /semantic

FROM scratch
COPY --from=native /semantic /semantic
COPY --from=jar /image/semantic /semantic-jvm
COPY --from=jar /src/cli/target/surefire-reports /surefire-reports
