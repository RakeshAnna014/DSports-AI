# syntax=docker/dockerfile:1
# Production image of the web app: the built static files behind nginx. Build context: frontend/.
FROM node:22-alpine AS build
WORKDIR /app
RUN corepack enable
COPY package.json pnpm-lock.yaml pnpm-workspace.yaml ./
RUN pnpm install --frozen-lockfile
COPY . .
RUN pnpm exec vite build

FROM nginxinc/nginx-unprivileged:1.27-alpine
# nginx fills ${BACKEND_URL}, ${BACKEND_HOST}, ${AI_URL}, ${AI_HOST} and ${DNS_RESOLVER} into this template when the container starts (so one image serves every environment).
COPY deploy/nginx.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /app/dist /usr/share/nginx/html
ENV PORT=8080 DNS_RESOLVER=8.8.8.8 NGINX_ENVSUBST_FILTER="BACKEND_|AI_|PORT|DNS_"
EXPOSE 8080
