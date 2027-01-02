FROM python:3.12-alpine@sha256:3ed2b2d6f92e4b4fce1ae0ea0e6759f05799626387ec288962e947565ab7d3dc AS base
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
WORKDIR /app
FROM base AS deps
COPY requirements*.txt ./
# Only zope.interface lacks musl wheels. Its C accelerator is optional.
RUN --mount=type=secret,id=build_ca,target=/run/secrets/build_ca \
    if [ -f /run/secrets/build_ca ]; then export PIP_CERT=/run/secrets/build_ca; fi; \
    pip install --no-cache-dir --require-hashes --only-binary=:all: -r requirements-build.txt && \
    pip install --prefix=/install --ignore-installed --no-cache-dir --require-hashes \
        --no-build-isolation --only-binary=:all: --no-binary=zope-interface -r requirements.txt
FROM base AS runtime
# Apply signed Alpine updates before the resulting image is scanned and pinned.
RUN --mount=type=secret,id=build_ca,target=/run/secrets/build_ca \
    if [ -f /run/secrets/build_ca ]; then export SSL_CERT_FILE=/run/secrets/build_ca; fi; \
    apk --no-cache upgrade
COPY --from=deps /install/ /usr/local/
RUN pip check && adduser -D -u 10001 crack && chown crack:crack /app
USER crack
COPY --chown=crack:crack . .
RUN DJANGO_DEBUG=1 python manage.py collectstatic --noinput
EXPOSE 8000
CMD ["daphne","-b","0.0.0.0","-p","8000","--access-log","/dev/null", \
     "--websocket-max-message-size","65536","--websocket-max-frame-size","65536", \
     "--websocket_connect_timeout","10","--ping-interval","25","--ping-timeout","15", \
     "config.asgi:application"]
