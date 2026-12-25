FROM python:3.12-slim AS deps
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
CMD ["daphne","-b","0.0.0.0","-p","8000","--access-log","/dev/null","config.asgi:application"]
