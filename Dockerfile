
FROM node:22-bookworm-slim

WORKDIR /app

COPY trade-pulse-backend-source.zip /tmp/source.zip

RUN apt-get update \
    && apt-get install -y --no-install-recommends unzip \
    && unzip /tmp/source.zip -d /app \
    && rm /tmp/source.zip \
    && npm ci \
    && npm run build \
    && apt-get purge -y unzip \
    && apt-get autoremove -y \
    && rm -rf /var/lib/apt/lists/*

ENV NODE_ENV=production
ENV REQUIRE_HTTPS=true
ENV AUTO_START_SCANNER=false
ENV SQLITE_PATH=/tmp/tradepulse.sqlite

CMD ["npm", "start"]

