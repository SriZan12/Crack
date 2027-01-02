# Crack

One person posts a joke. Other people discover it at random and add a **Dish**. Anyone in the conversation can **Dish back** on a reply. Only the creator can end the Crack. The whole thread then stays readable.

## Project

| Directory | Contents |
| --- | --- |
| [crack-mobile](crack-mobile/) | Compose Multiplatform UI, shared Kotlin client, Android and iOS hosts, desktop app and tests |
| [crack-backend](crack-backend/) | Django REST API, WebSockets, PostgreSQL, Redis, migrations and tests |
| [crack-staging](crack-staging/) | Private HTTPS and WSS stack, Android staging build instructions and device tests |
| [crack-deploy](crack-deploy/) | Environment boundaries, production template and [Phase 08C release guide](crack-deploy/RELEASES.md) |

## Run locally

Use Docker Compose v2, JDK 17 and Android SDK 35. On a fresh checkout, run the following from the repository root.

```sh
cd crack-backend
test -f .env || cp .env.example .env
docker compose up -d --build --wait
docker compose exec api python manage.py seed_demo
curl -fsS http://127.0.0.1:8000/health/ready/
cd ../crack-mobile
./gradlew :composeApp:assembleDebug
adb reverse tcp:8000 tcp:8000
adb install -r composeApp/build/outputs/apk/debug/composeApp-debug.apk
```

Open Crack on an attached Android device or emulator. Register two accounts on separate clients to try a full conversation. See the [client guide](crack-mobile/README.md) for desktop, iOS and test commands.

The example environment is for local development. Follow the [private staging guide](crack-staging/README.md) to generate a separate local identity and run the loopback-only TLS stack. Keep the generated credentials and signing keys outside version control.

## API and testing

- [Architecture](crack-backend/docs/architecture.md)
- [API contract](crack-backend/docs/contract.md) and [OpenAPI schema](crack-backend/docs/openapi.yaml)
- [Backend verification](crack-backend/docs/verification.md) and [mobile QA report](crack-mobile/QA-report.md)

The iOS host requires a Mac with Xcode. Hardware testing and public distribution remain separate release steps.
