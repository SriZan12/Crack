# Crack | Django backend

One joke starts a thread. Anyone else can Dish on it, everyone can answer a Dish, and the creator can close every branch. This directory contains the Phase 04 API and live conversation service. The [Compose client](../crack-mobile/) uses the same contract.

See [Phase 08B environment separation](../crack-deploy/) for the private QA and production profiles. This guide covers local DEV.

## Start locally

Use Docker Engine with Compose v2 and BuildKit. Run in the directory containing compose.yaml. Copy the environment example only on first setup. Its values are for a local machine.

~~~sh
test -f .env || cp .env.example .env
docker compose up -d --build --wait
docker compose exec api python manage.py seed_demo
curl -fsS http://127.0.0.1:8000/health/ready/
~~~

- [Swagger UI](http://127.0.0.1:8000/api/docs/) uses local static assets. Register a user under Identity, save the recovery code and put the access token in Authorize. Open Conversations and call GET discover.
- [OpenAPI](http://127.0.0.1:8000/api/schema/) is also checked into [docs/openapi.yaml](docs/openapi.yaml).
- [Django admin](http://127.0.0.1:8000/admin/) provides staff report review. Create a local administrator with **docker compose exec api python manage.py createsuperuser**.
- The optional debug-only demo command creates five sample authors with unusable passwords, eight open Cracks and one ended conversation on a fresh database. Run it again to add the new Comic Strip examples to an existing demo without duplicating posts. Sign up separately to post or reply.

The HTTP and WebSocket server runs on port 8000. PostgreSQL and Redis bind only on loopback ports 55432 and 56379. Compose runs migrations before serving. Stop with **docker compose down**. The named volume retains content. The PostgreSQL password initializes the volume only on its first start.

## Project map

Read the [Phase 04 architecture and code review](docs/review.md) for the fixes, migration impact and Phase 05 decision. The reviewed build adds a PostgreSQL trigger in **accounts.0002_revoke_devices**. Apply migrations before using the reviewed API.

| Area | Responsibility |
|---|---|
| [System design](docs/architecture.md) | HLD, low-level protocol, diagrams, data model, design decisions and capacity assumptions |
| [API decisions](docs/contract.md) | Resource map and operation semantics |
| [Client guide](docs/mobile.md) | REST examples, mobile session handling, live events, retry and reconnect |
| [Verification](docs/verification.md) | What was tested, how to repeat it and remaining risks |
| [Phase 08A](docs/hardening.md) | Enrollment policy, proxy trust, database permissions, verification and upgrade steps |
| [Operations](docs/operations.md) | Environments, secrets, deployment, backup and monitoring |
| accounts | Identity, credential rotation, recovery and user profiles |
| conversations | Commands, queries, PostgreSQL invariants, history and Channels |
| safety | Personal visibility, reports and staff review |
| common and config | JSON errors, logging, health checks, schema, routing and settings |

## Test and develop

Python 3.12 and uv are required on the host for these developer commands. Tests run against a separate PostgreSQL test database. The test role needs CREATEDB. Use a dedicated local Redis instance. Never run these scripts against production.

~~~sh
docker compose up -d --wait db redis
set -a
. ./.env
set +a
uv sync --frozen
uv run --frozen python manage.py collectstatic --noinput
uv run --frozen python manage.py migrate
uv run --frozen python manage.py check
uv run --frozen python manage.py makemigrations --check --dry-run
uv run --frozen pytest -q
uv run --frozen ruff check .
uv run --frozen ruff format --check .
uv run --frozen python manage.py spectacular --validate --fail-on-warn --file docs/openapi.yaml
~~~

To exercise three real WebSocket clients alongside HTTP, run **uv run --frozen python scripts/smoke.py** while the API container is up. This adds three random local members and one ended thread per run. To run the server directly, start only the database and Redis services, load the environment above, then run **uv run --frozen daphne -b 127.0.0.1 -p 8000 config.asgi:application**.

The lockfile pins application and developer packages. When dependencies change, run **uv lock** followed by **uv export --frozen --no-dev --no-emit-project -o requirements.txt**. Docker installs runtime packages with hash verification. See the operations guide for build environments with a private CA.
