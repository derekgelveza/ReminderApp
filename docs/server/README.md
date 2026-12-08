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
iPhone app ──HTTPS──> Cloudflare Tunnel ──> Traefik (k3s) ──> reminder-api pod ──> Supabase Postgres (schema "app")
                                                                 │
                                    (namespace reminder-app,     ├──> ollama pod (GPU node, local model)
                                     internal only)              ├──> searxng pod ──> public search engines
                                                                 ├──> public web pages (guarded page reader)
                                                                 ├──> YouTube Data API (optional)
                                                                 └──> SMTP (verification / reset codes)
```

- **Reminders stay on the phone** (SwiftData). The server stores only accounts and tutorials, keyed by the task's UUID.
- **Stateless auth**: 15-minute JWT access tokens plus rotating 30-day refresh tokens.
- **No AI provider**: the model runs on your GPU through Ollama; no task text goes to a hosted AI.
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
  db/schema.sql  Database schema, least-privilege role and RLS for Supabase
  Dockerfile     Non-root distroless image
  .env.example   Every environment variable (copy to .env, which git ignores)
deploy/k8s/      API, Ollama (GPU), SearXNG, NetworkPolicies, Ingress for k3s
```

## Setup

### 1. Database (Supabase)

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

Fill in `.env`:

| Variable | Required | Notes |
| --- | --- | --- |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | yes | Session pooler, `sslmode=require` |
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

> **Note:** this branch was written against Spring Boot 4.1.1 without a Maven build available in the authoring environment. The pure-Java security logic was compiled and tested; the Spring wiring hasn't been compiled yet. Run `./mvnw -q package` first and fix anything it flags.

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
```

- **Hostname check:** it first makes sure the hostname is free (DNS, an HTTPS probe, and other namespaces' Ingresses when kubectl works), and stops if it isn't.
- **Output:** `deploy/dist/reminder-app.yaml` and `deploy/dist/reminder-secrets.yaml`. Both are git-ignored. Import the secrets file first, then the app file (Rancher › Import YAML), or use `--apply`.
- **Model download:** the app file includes a one-time Job that downloads the model into Ollama, so there's no manual `ollama pull`.
- **Generated secrets:** missing `JWT_SECRET`, `CODE_PEPPER` and `SEARXNG_SECRET` are generated and saved into `User/.env`.
- **Afterwards:** add the hostname as a Cloudflare Tunnel public hostname pointing at Traefik, open `https://<host>/health`, and set `APIBaseURL` in `reminderapp-ios/AppInfo.plist`.

### 6. Deploy to k3s by hand

```bash
cd User
docker build -t REGISTRY/reminder-api:TAG .
docker push REGISTRY/reminder-api:TAG

# edit deploy/k8s/deployment.yaml (image) and ingress.yaml (host), then:
kubectl apply -f ../deploy/k8s/namespace.yaml
kubectl -n reminder-app create secret generic reminder-api-env --from-env-file=.env
kubectl -n reminder-app create secret generic searxng-env --from-literal=SEARXNG_SECRET="$(openssl rand -hex 32)"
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
