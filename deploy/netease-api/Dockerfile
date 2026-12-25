FROM node:24-alpine@sha256:deb5d6677935319519001805859a80efb24b45a7e9e291f574809f3b938eba6f AS api
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --ignore-scripts --omit=dev --no-audit --no-fund --fetch-retries=2 \
    && npm cache clean --force
COPY server.cjs ./
USER node
ENV NODE_ENV=production
EXPOSE 3000
CMD ["node", "server.cjs"]

FROM api AS bridge
COPY bridge.cjs music.cjs ./
CMD ["node", "bridge.cjs"]

FROM api AS account
COPY auth/ ./auth/
CMD ["node", "auth/server.cjs"]
