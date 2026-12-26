# Multi-stage Dockerfile for Tomato Live React + TypeScript + Vite Frontend
# Served through NGINX on the same public origin as /api, /docs, and /actuator/health.

FROM node:20-alpine AS build
WORKDIR /app

# Install dependencies cleanly using lockfile
COPY package.json package-lock.json ./
RUN npm ci

# Copy frontend source and build production bundle (relative /api paths)
COPY . .
RUN npm run build

FROM nginx:1.27-alpine AS runtime

# Remove default static placeholder page and copy built SPA bundle
RUN rm -rf /usr/share/nginx/html/*
COPY --from=build /app/dist /usr/share/nginx/html

EXPOSE 80
CMD ["nginx", "-g", "daemon off;"]
