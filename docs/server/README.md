# Reminder API (Spring Boot backend)

The server behind the Heads Up iOS app. It handles accounts, saves each user's tutorials, and runs the AI tutorial feature on a self-hosted model on your GPU, with web search. Code lives in [`User/`](../../User).

| Doc | What's in it |
| --- | --- |
| [API.md](API.md) | Every endpoint, request and response |
| [SECURITY.md](SECURITY.md) | Threat model, every vulnerability fixed, residual risks, ops checklist |
| [AI.md](AI.md) | How the local model and its web access are boxed in to "describe the process + find videos" |
| [IOS_INTEGRATION.md](IOS_INTEGRATION.md) | How the Swift app talks to this server |

## Architecture

```text
iPhone app ──HTTPS──> Cloudflare Tunnel ──> Traefik (k3s) ──> reminder-api pod ──> postgres pod (primary, schema "app")
                                                                 │                        │ nightly backup + copy
                                                                 │                        └──> Supabase Postgres (secondary)
                                    (namespace reminder-app,     ├──> [gpu-gate] ──> ollama pod (GPU node, local model)
                                     internal only)              ├──> searxng pod ──> public search engines
                                                                 ├──> public web pages (guarded page reader)
                                                                 ├──> YouTube Data API (optional)
                                                                 └──> SMTP (verification / reset codes)
```

Production runs at `https://reminder.howellsas.com` (see [Production deployment](#production-deployment)). `[gpu-gate]` exists only there: it shares the one GPU between this app and other homelab apps. A plain deploy from this repo talks to Ollama directly.

- **Reminders live on the phone** (SwiftData) and are backed up to the server through `/api/sync` when signed in, so they can be restored on another device. Tutorials are kept in a shared server library; each phone caches only the ones it uses.
- **Stateless auth**: 15-minute JWT access tokens plus rotating 30-day refresh tokens.
- **No AI provider**: the model runs on your GPU through Ollama; no task text goes to a hosted AI.
- **Two databases**: Postgres in the cluster is the primary. Supabase is kept as a secondary: a nightly job copies the data into it, and the API can be pointed at it with one packager flag if the cluster database is down. See [Database](#1-database).
- **No secrets in the app**: the DB password, signing keys and optional YouTube key exist only as server environment variables.

## Layout

```text
User/
  src/main/java/com/derekgelvez/user/
    ai/          Ollama client, research/answer generator, SearXNG search, SSRF-guarded page reader,
                 YouTube client, input sanitizer, scope pre-filter, output validator, prompts
    config/      Security chain, JWT filter, request guard, mail, typed properties
    controller/  /auth, /users/me, /api/tutorials, /health, error handler
    dto/         Request/response records with validation
    model/       JPA entities and list converters
    repository/  Spring Data repositories (all tutorial queries are owner-scoped)
    security/    JWT service, rate limiter, client-IP resolver, crypto helpers
    service/     Auth, codes, refresh tokens, users, tutorials, AI pipeline, cleanup job
  db/schema.sql  Database schema, least-privilege role and RLS (runs on Supabase and plain Postgres)
  Dockerfile     Non-root distroless image
  .env.example   Every environment variable (copy to .env, which git ignores)
deploy/k8s/      API, Postgres (+ schema Job, nightly backup), Ollama (GPU), SearXNG, NetworkPolicies, Ingress
deploy/package.py  Renders everything for a hostname, builds the image, writes the private Secrets file
```

## Setup

### 1. Database

| | Primary: Postgres in the cluster (default) | Secondary: Supabase |
| --- | --- | --- |
| Packager | `--db cluster` (default) | `--db supabase` |
| Setup | None. The `db-init` Job applies `schema.sql` and sets the `reminder_api` password | Steps below, once |
| Data | `postgres` StatefulSet, 10 Gi volume, reachable only from the API, the schema Job and the backup job | Copied nightly from the primary with `--mirror-supabase` |
| Backups | `db-backup` CronJob, 03:17 Denver time: `pg_dump` to the `postgres-backups` volume, kept 14 days | Supabase's own backups |

**Keeping Supabase as the secondary:** do the Supabase steps below once, put its connection in `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` in `User/.env`, and deploy with `--mirror-supabase`. Each night, after the backup, the CronJob replaces Supabase's app data with the primary's in a single transaction (if anything fails, Supabase keeps the previous night's copy). It logs in as `reminder_api`, which can change data but not the schema.

**Failing over:** if the cluster database is unavailable, re-run the packager with `--db supabase` and import the two files again. The API then runs from Supabase, missing at most the changes since the last nightly copy. To move back, restore Supabase's newer data into the cluster first (dump it with `pg_dump --data-only --schema=app` as the Supabase `postgres` user and load it into the cluster's `reminder` database), then deploy with `--db cluster` again. Otherwise the next nightly copy overwrites Supabase with the older cluster data.

**Restoring a backup:** `kubectl -n reminder-app exec -i statefulset/postgres -- pg_restore --clean --if-exists -U postgres -d reminder < reminder-YYYYMMDD-HHMM.dump`. Copy the file out of the `postgres-backups` volume first, or point that volume at your NAS by giving the PVC a NAS-backed storage class.

#### Supabase setup (only for the secondary or `--db supabase`)

1. Supabase dashboard → SQL editor → paste and run [`User/db/schema.sql`](../../User/db/schema.sql).
2. In a **separate, unsaved** query, give the API role a password:
   `alter role reminder_api with login password '<openssl rand -base64 36>';`
3. Project Settings → Data API → make sure `app` is **not** in "Exposed schemas".
4. Connect → **Session pooler** gives you the host. Username is `reminder_api.<project-ref>`.

### 2. Secrets

```bash
cd User
cp .env.example .env          # .env is git-ignored; never commit it
openssl rand -base64 48       # run twice: one value for JWT_SECRET, one for CODE_PEPPER
```

Fill in `.env` (the packager generates the random values for you):

| Variable | Required | Notes |
| --- | --- | --- |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Supabase only | Supabase session pooler, `sslmode=require`. With the in-cluster database the packager sets the API's values itself |
| `PG_SUPERUSER_PASSWORD`, `PG_APP_PASSWORD` | generated | In-cluster Postgres passwords. The packager creates them; changing `PG_APP_PASSWORD` re-runs the schema Job with the new password |
| `JWT_SECRET` | yes | base64, ≥ 32 bytes. Rotating it signs everyone out |
| `CODE_PEPPER` | yes | base64, ≥ 32 bytes, different from `JWT_SECRET` |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM` | yes | Gmail needs an app password. A domain + transactional provider works better with Apple's private relay |
| `AI_BASE_URL` | no | Default `http://ollama:11434` (in-cluster service) |
| `AI_MODEL` | no | Default `qwen3:8b`; see [AI.md](AI.md#choosing-a-model-12-gb-vram) |
| `AI_PER_USER_DAILY_LIMIT` / `AI_GLOBAL_DAILY_LIMIT` | no | Defaults 20 / 500 generations per day |
| `AI_MAX_CONCURRENT` / `AI_TIMEOUT` | no | Defaults 1 (one GPU) / 50 s per model call |
| `SEARCH_BASE_URL` / `SEARCH_ENABLED` / `WEB_FETCH_ENABLED` | no | Default `http://searxng:8080`, on, on |
| `YOUTUBE_API_KEY` | no | Without it, videos come from SearXNG's video search |
| `CLIENT_IP_HEADER` | no | `CF-Connecting-IP` behind Cloudflare Tunnel; empty otherwise |

If you add a YouTube key, restrict it to "YouTube Data API v3" in Google Cloud.

### 3. Run locally

```bash
cd User
set -a; source .env; set +a      # PowerShell: Get-Content .env | % { if ($_ -match '^(\w+)=(.*)$') { [Environment]::SetEnvironmentVariable($matches[1], $matches[2]) } }
./mvnw spring-boot:run
curl http://localhost:8080/health   # {"status":"ok"}
```

Locally the API expects Ollama and SearXNG at the URLs above. For a quick local run: `ollama serve` + `ollama pull qwen3:8b` and set `AI_BASE_URL=http://localhost:11434`. Run SearXNG with Docker, or set `SEARCH_ENABLED=false`.

`./mvnw test` runs the unit tests. The Spring context test runs only when `DB_URL` is set.

The production image pipeline runs `./mvnw -B test` and builds the image on every deploy, and the backend has been running live since Dec 8, 2026.

### 4. GPU node prerequisites

The RTX 3060 has to be visible to a k3s node. Check first:

```bash
kubectl describe node <gpu-node> | grep nvidia.com/gpu   # must show nvidia.com/gpu: 1 under Capacity
```

If it doesn't show:

1. On that node: install the NVIDIA driver and `nvidia-container-toolkit`, then restart k3s. k3s auto-detects the `nvidia` containerd runtime.
2. `kubectl apply -f deploy/k8s/runtimeclass-nvidia.yaml`
3. Install the NVIDIA device plugin (`kubectl apply -f https://raw.githubusercontent.com/NVIDIA/k8s-device-plugin/<version>/deployments/static/nvidia-device-plugin.yml`, with `runtimeClassName: nvidia` added to its pod spec), or use the NVIDIA GPU Operator.
4. `kubectl label node <gpu-node> gpu=nvidia`

If the GPU is attached to the Proxmox host rather than a k3s VM, it needs PCI passthrough to that VM, or a k3s agent on the host, before any of this works.

### 5. Deploy to k3s with the packager (recommended)

`deploy/package.py` (Python 3, standard library only) builds the image, renders every manifest for a hostname, and turns `User/.env` into a private Secrets file:

```bash
python deploy/package.py --host reminder.howellsas.com --image ghcr.io/chevvyy/reminder-api --push
#   --tar          instead of --push: save an image tarball for `sudo k3s ctr images import`
#   --no-build     use an image that already exists (with --tag)
#   --model NAME   Ollama model to pull and use (default qwen3:8b)
#   --apply        kubectl apply everything and wait for the rollout
#   --pull-secret  imagePullSecret name for a private registry
#   --force        deploy even if the hostname looks in use
#   --db supabase  use Supabase as the database instead of the in-cluster Postgres
#   --mirror-supabase  copy the in-cluster data to Supabase every night (secondary)
```

- **Hostname check:** it first makes sure the hostname is free (DNS, an HTTPS probe, and other namespaces' Ingresses when kubectl works), and stops if it isn't.
- **Output:** `deploy/dist/reminder-app.yaml` and `deploy/dist/reminder-secrets.yaml`. Both are git-ignored. Import the secrets file first, then the app file (Rancher › Import YAML), or use `--apply`.
- **Model download:** the app file includes a one-time Job that downloads the model into Ollama, so there's no manual `ollama pull`.
- **Database:** by default the app file includes Postgres, the `db-init` Job (with `schema.sql` rendered into a ConfigMap) and the nightly backup. The API waits on the database: it may restart once or twice on the first deploy until `db-init` finishes.
- **Generated secrets:** missing `JWT_SECRET`, `CODE_PEPPER`, `SEARXNG_SECRET`, `PG_SUPERUSER_PASSWORD` and `PG_APP_PASSWORD` are generated and saved into `User/.env`.
- **Afterwards:** add the hostname as a Cloudflare Tunnel public hostname pointing at Traefik, open `https://<host>/health`, and set `APIBaseURL` in `reminderapp-ios/AppInfo.plist` (already set to `https://reminder.howellsas.com` in git).

### 6. Deploy to k3s by hand

```bash
cd User
docker build -t REGISTRY/reminder-api:TAG .
docker push REGISTRY/reminder-api:TAG

# edit deploy/k8s/deployment.yaml (image) and ingress.yaml (host), then:
kubectl apply -f ../deploy/k8s/namespace.yaml
kubectl -n reminder-app create secret generic reminder-api-env --from-env-file=.env
kubectl -n reminder-app create secret generic searxng-env --from-literal=SEARXNG_SECRET="$(openssl rand -hex 32)"
# in-cluster database: see the comments in deploy/k8s/kustomization.yaml for postgres-env,
# the db-schema ConfigMap, and the DB_* values reminder-api-env needs
kubectl apply -k ../deploy/k8s

# download the model into the Ollama volume (one time, ~5 GB)
kubectl -n reminder-app exec deploy/ollama -- ollama pull qwen3:8b
```

Point a Cloudflare Tunnel public hostname at Traefik for the Ingress host. Don't expose the service any other way. Ollama and SearXNG have no Ingress and must stay internal.

Checks:
- The NetworkPolicies assume Traefik pods are labelled `app.kubernetes.io/name: traefik` in `kube-system` (k3s default): `kubectl -n kube-system get pods --show-labels`.
- If SearXNG crash-loops on a read-only filesystem or user error, set `readOnlyRootFilesystem: false` or drop `runAsUser` in `searxng.yaml`. Image versions differ.
- After pulling models you can delete Ollama's egress rule in `networkpolicy.yaml` to air-gap it.

To rotate a secret: edit `.env`, re-create the Secret (`kubectl -n reminder-app delete secret reminder-api-env`, then the create command), then `kubectl -n reminder-app rollout restart deploy/reminder-api`.

## Production deployment

The live backend runs on Devin's k3s homelab. Its deploy config lives in a separate private repo, `chevvyy/reminder-app`, which holds only the image pipeline and the homelab overlay; none of the team's code is copied there.

| | |
| --- | --- |
| URL | `https://reminder.howellsas.com` (Cloudflare Tunnel → Traefik → Ingress `reminder-api`) |
| Namespace | `reminder-app` |
| Image | `ghcr.io/chevvyy/reminder-api:<short sha>`, built by GitHub Actions from the commit of this repo pinned in `UPSTREAM_SHA` |
| Build checks | `./mvnw -B test`, then a Trivy scan that fails the build on any fixable CRITICAL vulnerability; the pushed image carries an SBOM and provenance |
| Rendering | `deploy/package.py --db cluster --no-build --pull-secret ghcr`, then a kustomize overlay (homelab labels, pinned `ollama`/`searxng`/`postgres` tags, `local-path` storage for Postgres and Ollama, backups on NAS storage) |
| Database | In-cluster Postgres (primary). Supabase mode exists but is not in use |
| Secrets | Generated by the packager, plus a separately managed `reminder-smtp` Secret (mail settings, optional YouTube key) |

**Deploying a new version:** merge to `main`, then bump `UPSTREAM_SHA` in `chevvyy/reminder-app` to the new commit. Actions builds, tests, scans and pushes the image; the overlay is then re-rendered and applied.

### gpu-gate (shared GPU)

The homelab has one GPU for several AI apps, so production puts a small proxy, `gpu-gate`, in front of Ollama and sets `AI_BASE_URL=http://gpu-gate:11434/reminder`. The homelab controller can give the GPU to one app at a time or leave it shared. While another app owns it, the gate answers this API's model calls with a fast 503. What that means for users is in [AI.md](AI.md#shared-gpu-in-production).

### Fixes applied at build time (should move into this repo)

The pipeline patches the pinned commit before building. Each of these is a real problem in `main` and should be fixed here so the overrides can be removed:

| Problem | Override in production |
| --- | --- |
| Spring Boot 4.1.1 pulls Tomcat 11.0.24, which has 4 fixable CRITICAL CVEs (auth/constraint bypass) | `<tomcat.version>11.0.29</tomcat.version>` in `User/pom.xml` |
| `gcr.io/distroless/java21-debian12` ships a `libbrotli1` with a fixable CRITICAL | `java21-debian13:nonroot` base in `User/Dockerfile` |
| `deploy/k8s/db-init.yaml`: Kubernetes turns `$$` in container args into `$`, so psql receives `do $ begin` and the Job fails | `$$` escaped as `$$$$` in the rendered Job |
