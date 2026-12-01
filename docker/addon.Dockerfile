# Fork addition: image for the Home Assistant add-on (felipefc10/hassio-easa-logbook).
# Built by .github/workflows/sync-release.yml from the linux/arm64 binary.
FROM alpine:3.20

LABEL org.opencontainers.image.source="https://github.com/felipefc10/web-logbook" \
    org.opencontainers.image.title="Web Logbook with cloud sync" \
    org.opencontainers.image.description="Web Logbook (vsimakhin/web-logbook) with Firestore sync, for the Home Assistant add-on"

RUN apk add --no-cache ca-certificates openssl jq

WORKDIR /web-logbook
ARG TARGETARCH
COPY ./dist/web-logbook-linux-${TARGETARCH}/web-logbook /web-logbook/web-logbook
COPY ./docker/addon-run.sh /run.sh
RUN chmod +x /run.sh /web-logbook/web-logbook

EXPOSE 4000
ENTRYPOINT ["/run.sh"]
