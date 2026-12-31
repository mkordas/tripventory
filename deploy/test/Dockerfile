FROM eclipse-temurin:21-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends nginx-light && rm -rf /var/lib/apt/lists/*
COPY nginx.conf /etc/nginx/nginx.conf
COPY web/ /srv/web/
COPY craft/ /srv/craft/
COPY backend.jar /srv/backend.jar
ENV SERVER_PORT=8081 SERVER_ADDRESS=127.0.0.1 SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE=0 SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=4 SPRING_DATASOURCE_HIKARI_IDLE_TIMEOUT=60000
RUN chmod -R a+rX /srv/web /srv/craft && chmod a+r /srv/backend.jar
USER www-data
RUN nginx -t
ENTRYPOINT ["/bin/bash","-ec","nginx && exec java -XX:MaxRAMPercentage=63 -jar /srv/backend.jar"]
