FROM python:3.12-slim@sha256:df5f432ededef71dda688441d1e57f631b2427541ac6cce5cf65da41745d3f76 AS deps
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
WORKDIR /app
COPY requirements.txt .
RUN --mount=type=secret,id=build_ca,target=/run/secrets/build_ca if [ -f /run/secrets/build_ca ]; then export PIP_CERT=/run/secrets/build_ca; fi; pip install --no-cache-dir --require-hashes -r requirements.txt
FROM deps AS runtime
RUN useradd --create-home --uid 10001 crack && chown crack:crack /app
USER crack
COPY --chown=crack:crack . .
RUN DJANGO_DEBUG=1 python manage.py collectstatic --noinput
EXPOSE 8000
CMD ["daphne","-b","0.0.0.0","-p","8000","--access-log","/dev/null", \
     "--websocket-max-message-size","65536","--websocket-max-frame-size","65536", \
     "--websocket_connect_timeout","10","--ping-interval","25","--ping-timeout","15", \
     "config.asgi:application"]
