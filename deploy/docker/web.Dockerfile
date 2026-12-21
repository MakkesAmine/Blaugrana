# docker build -f deploy/docker/web.Dockerfile -t blaugrana/web .
FROM node:24-alpine AS build
WORKDIR /src
COPY web/package.json web/package-lock.json web/
RUN cd web && npm ci
COPY stadium stadium
COPY web web
# the private picture folder never goes into an image
RUN rm -rf web/public/local && cd web && npm run build

FROM nginxinc/nginx-unprivileged:1.29-alpine
COPY deploy/docker/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /src/web/dist /usr/share/nginx/html
