
FROM node:22-bookworm-slim

WORKDIR /app

COPY backend/ /app/

RUN npm ci && npm run build

ENV NODE_ENV=production
ENV REQUIRE_HTTPS=true
ENV AUTO_START_SCANNER=false
ENV SQLITE_PATH=/tmp/tradepulse.sqlite

CMD ["npm", "start"]

