FROM maven:3.9.9-eclipse-temurin-17 AS build

WORKDIR /workspace

COPY . .

RUN mvn -q -pl ms-facturacion -am -DskipTests -Dmaven.test.skip=true package

FROM eclipse-temurin:17-jre-alpine

WORKDIR /app

COPY --from=build /workspace/ms-facturacion/target/*.jar app.jar

COPY --from=build /workspace/ms-facturacion/src/main/resources/xsd /xsd

RUN mkdir -p /certificados /archivos-fiscales && chmod 700 /certificados

EXPOSE 8085

ENTRYPOINT ["sh", "-c", "umask 077; if [ -n \"$SUNAT_CERT_BASE64\" ]; then printf '%s' \"$SUNAT_CERT_BASE64\" | base64 -d > /certificados/maranatha-beta.p12 || exit 1; fi; exec java -jar /app/app.jar"]