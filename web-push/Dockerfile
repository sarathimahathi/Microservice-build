FROM node:24-alpine
WORKDIR /srv
COPY package*.json ./
RUN npm ci --omit=dev --ignore-scripts --no-audit --no-fund
COPY server.mjs ./
USER node
CMD ["node","server.mjs"]
