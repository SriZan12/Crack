# Keep the reviewed upstream binary and major version. Apply signed distro updates.
ARG BASE
FROM ${BASE}
ARG SERVICE
RUN --mount=type=secret,id=build_ca,target=/run/secrets/build_ca \
    set -eu; \
    if [ -f /run/secrets/build_ca ]; then export SSL_CERT_FILE=/run/secrets/build_ca; fi; \
    apk --no-cache upgrade; \
    if [ "$SERVICE" = postgres ]; then \
        grep -q 'exec gosu postgres' /usr/local/bin/docker-entrypoint.sh; \
        apk add --no-cache su-exec; \
        ln -sf /sbin/su-exec /usr/local/bin/gosu; \
        test "$(gosu postgres id -un)" = postgres; \
    elif [ "$SERVICE" = nginx ]; then \
        # Health probes run on the host. The edge only serves HTTP and WebSockets.
        apk --no-network del curl; \
        test ! -x /usr/bin/curl; \
        nginx -t; \
    fi
