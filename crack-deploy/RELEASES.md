# Phase 08C | Backend delivery and recovery

The repository supplies workflows and host commands. Uploading this change enables CI on main and pull requests. Publishing and promotion each need a separate repository variable. The workflows have no production login, cloud credentials or inbound connection to either environment. The production host pulls approved images. Public access stays disabled.

## Release path

| Event | Work | Result |
| --- | --- | --- |
| Pull request to main or ordinary main build | Native x64 and Arm64 jobs run on disposable GitHub-hosted Ubuntu. Read-only repository token, no deployment credentials. | The required check is **Backend gate**. A failed build, audit, scan, migration, live test or restore stops it. |
| Protected main build with publication enabled | Run the same jobs. Only after successful checks, authenticate to GHCR and push the tested native images. Assemble the two native API manifests into one immutable index and attest it. | The run summary identifies the source commit and the candidate digest. No deployment. |
| Private DEV acceptance | A trusted operator verifies the build attestation and reruns the release stack with disposable data. | Keep the results with release review evidence. |
| Manual promotion on protected main | Verify build provenance and the configured production reviewer rule. Pull the exact digest for each CPU, repeat TLS, restore and scanning checks, then wait for GitHub environment approval. | A second attestation binds production approval to that digest and commit. |
| Authorized production operator | Verify both attestations locally, compare the running services, check backup evidence, review the migration plan, then explicitly switch the API. | A lock serializes production operations. The release record retains the previous image. No automatic database downgrade. |

[Backend workflow](../.github/workflows/backend.yml) · [Native checks](../.github/workflows/check-image.yml) · [Promotion workflow](../.github/workflows/promote.yml)

The separate [Registry access check](../.github/workflows/registry.yml) runs on same-repository pull requests that change registry integration and can also be started manually. It checks GHCR login with a read-only job token and no checkout. A successful login leaves package visibility, push permission and signed publication to be verified on protected main. Only require **Backend gate** for every pull request because the registry check has path filters.

## Run checks locally

Use a disposable Linux Docker host with Compose v2, Buildx, JDK 17 with keytool, OpenSSL 3, Python 3.12, uv 0.13.9, Bash, jq and curl. Start at the repository root. Reserve ports 18086, 55586, 56386 and 18543 on loopback and the 172.30.87.0/28 Docker subnet. Allow several GiB for the scanner database and images. The checks create and remove only their randomly named temporary projects. They never start or stop the existing private QA project.

~~~bash
set -euo pipefail
export CI_IMAGE_TAG="crack-tested:$(git rev-parse HEAD)"
./crack-deploy/ci
tools=$(mktemp -d)
./crack-deploy/scanners "$tools"
PATH="$tools:$PATH" ./crack-deploy/scan "$CI_IMAGE_TAG" "$tools/reports"
~~~

The check validates uv lock and export consistency, Ruff, Python dependency audits, schema and migration drift, pytest, upgrades from the initial accounts migration, static assets, HTTP and WebSockets. It runs a TLS rehearsal with synthetic users and restores a logical backup into a second database to check counters, triggers and permissions.

The release job uses the pinned [service bases](services/bases.json) and applies signed Alpine updates before scanning. The PostgreSQL derivative uses Alpine's su-exec for the entrypoint's privilege drop. The Nginx image removes curl and its unused dependencies. Keep curl on the operator host for release probes. The API builds the optional zope.interface extension package with hash-pinned, build-only tools. Python packages stay pinned. Distro packages can change between builds. Promote the signed digest without rebuilding it.

Each native API has three image IDs in its labels. The registry tags for those components are lookup keys. The pull checks the IDs against the signed API and records the corresponding registry digests. A substituted tag fails verification. Ordinary local DEV and the pre-existing private QA stack retain their own base images. Their isolation and lifecycle remain separate from release validation.

Syft produces SPDX inventories and Grype checks the installed packages in the four final images. Any critical match or high match with a published fix blocks publication. The full report retains unfixed, unknown and lower-severity findings for triage. A scanner error also stops the workflow. Refresh the base digest and rebuild when advisories change. Never weaken the gate to obtain a release.

## GitHub activation and cost controls

1. Review and merge the workflows through a pull request. Set the main ruleset to require reviews and **Backend gate**, restrict bypass and protect workflow and deployment files. Allow only reviewed Actions pinned by commit. Keep untrusted PR jobs on disposable hosted runners.
2. Verify package privacy and Actions permissions for the private package `ghcr.io/srizan12/crack-api`. Restrict package writes to the protected main workflow. Set the repository variable `CRACK_PUBLISH=true` only when authorized. A manual run of **Backend** on protected main can then generate a candidate. Partial builds can leave unpromoted child tags. Retain all components of supported and rollback releases.
3. Create the GitHub environment `production` with deployment limited to main, required reviewers and self-review prevention. Use an independent reviewer. If no reviewer is available, keep promotion disabled. After DEV sign-off, enable `CRACK_PROMOTE=true`. Run **Approve production image** on main with the exact candidate digest and a public-safe review ID such as `QA-184`. The ID is public in the attestation. Keep sensitive evidence elsewhere. A new main commit requires a new candidate.
4. Keep the GitHub Actions and Packages paid-usage budgets at zero with spending stopped, and do not select larger runners. Standard hosted runners are free for this public repository. GHCR currently provides free container storage and bandwidth. Reports expire in one day. Monitor quotas and package retention. Recheck the policy before changing visibility or enabling a paid plan.

Official references checked for this design include [Actions billing](https://docs.github.com/en/billing/concepts/product-billing/github-actions), [Packages billing](https://docs.github.com/en/billing/concepts/product-billing/github-packages), [runner labels](https://docs.github.com/en/actions/reference/runners/github-hosted-runners), [environment protections](https://docs.github.com/en/actions/reference/workflows-and-actions/deployments-and-environments) and [attestation verification](https://cli.github.com/manual/gh_attestation_verify).

## Outbound acceptance and release

Operators need a clean checkout of the reviewed commit, Docker read access to the private package and a current authenticated GitHub CLI supporting `gh attestation verify`. Supply read-only credentials through the host's credential store. Use the locked virtual environment for the HTTPS and native WebSocket probes. Never give a production token or key to the DEV machine.

~~~bash
uv sync --directory crack-backend --frozen --python 3.12
# On DEV, set DEV_IMAGE to the full ghcr.io/srizan12/crack-api@sha256 reference.
crack-backend/.venv/bin/python crack-deploy/release.py dev
~~~

On the separate production host set `PROD_RUNTIME`, `PROD_API_HOST` and `PROD_IMAGE` using [the environment guide](README.md). Install the independent credentials and TLS files. Use a local Linux Docker daemon with at least 2 GiB free before a switch, plus capacity for image downloads, database growth, migrations and backup operations.

~~~bash
release() { crack-backend/.venv/bin/python crack-deploy/release.py "$@"; }
release prepare
~~~

Preparation verifies the approved image and generates `$PROD_RUNTIME/images.env`. It starts no services. The first host bootstrap, data service changes and backup storage require separate infrastructure authorization. For that maintenance, use the production project with `--env-file "$PROD_RUNTIME/images.env" -f crack-deploy/compose.prod.yaml` and the reviewed configuration. Never use `down --volumes` on a persistent deployment. The API switch refuses to replace a database, Redis or edge container running a different image. Plan separately for maintenance when those digests change.

For an existing restricted pilot, supply two owner-only files in `PROD_RUNTIME`, each mode 600.

- `backup.json` must contain `database` equal to `crack_prod`, `image` equal to the current API registry reference, `verified_at` as a Unix timestamp within 24 hours, and `recovery_point` as the verified backup identifier. The backup operator must verify independent encrypted storage and restoration. The command checks evidence freshness and scope. It does not create or remotely verify backups.
- `probe.json` holds `access` for a short-lived low-privilege test session and `thread` as the integer ID of a small readable pilot thread. Use an approved test account. Refresh before cutover. Never enable public registration for the probe.

~~~bash
release plan
# Confirm additive migration safety and previous-client compatibility before applying.
release apply --confirm-compatible-image "$PROD_IMAGE"
~~~

The host executes the migration command once with the dedicated login. A failed migration leaves the old API in place. The switch recreates only the API and waits for container readiness. The probe verifies HTTPS liveness, an authenticated read and a WSS ready event through the loopback TLS edge. A single API instance means a short interruption is possible. Keep external monitoring active.

## Failure handling

Inspect `release.json`, current container state and the migration table before acting. If a migration failed, stop promotion and inspect partial work. Repair forward or restore a verified backup into a separate target. An unresolved release record blocks another normal release. Reconcile it against the actual running digest and schema under operator review.

If the new API is unhealthy and the schema remains compatible, set `PROD_IMAGE` to the previous full reference in the record. Retain the active service configuration. The command verifies the previous revision's approvals and never runs migrations.

~~~bash
release rollback --confirm-compatible-image "$PROD_IMAGE"
~~~

If no candidate container exists or the prior image is incompatible, keep traffic restricted and use the recovery runbook. Verify data integrity, probes and error rates before restoring traffic. Never infer schema compatibility from a successful container start.
