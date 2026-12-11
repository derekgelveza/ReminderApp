# Security

What the backend defends against, how, and what's left for you to do operationally.

## What's protected

| Asset | Why it matters |
| --- | --- |
| GPU node and local model | Abuse = GPU tied up; it sits inside the homelab |
| Optional YouTube API key | Theft = quota used by someone else |
| Accounts (email + password hash) | Takeover, credential stuffing, privacy |
| Users' tutorials and task titles | Private household info |
| Database credentials / signing keys | Full compromise |
| Your homelab network | The pod runs inside your k3s cluster |

## Vulnerabilities found and fixed

Starting point: the original `User` module (commit `ef97e70`).

| # | Severity | Issue (before) | Fix (now) | Where |
| --- | --- | --- | --- | --- |
| 1 | High | `GET /users/` returned every user to any signed-in user | Endpoint removed; only `/users/me` exists. Unknown routes are `denyAll` | `UserController`, `SecurityConfiguration` |
| 2 | High | 6-digit code, unlimited guesses: brute-forceable in the 15-minute window | 5 attempts per code then it's burned; per-IP and per-email rate limits; row lock so parallel guesses can't race the counter | `CodeService`, `AuthController` |
| 3 | High | No account deletion (App Store 5.1.1(v)) | `DELETE /users/me` with password; DB cascades remove all data | `UserService`, `schema.sql` |
| 4 | High | Account pre-hijacking: anyone could register a victim's email and the victim's later verification would activate it | Verification needs the code **and** the signup password; re-signup replaces the pending password; unverified accounts purged after 7 days | `AuthenticationService.verify`, `MaintenanceJobs` |
| 5 | Medium | No rate limiting anywhere | Global 300/min/IP filter; per-endpoint per-IP and per-email limits; per-user limits on AI, saves, password and delete | `RequestGuardFilter`, `RateLimitService` |
| 6 | Medium | Account enumeration: "already exists", "not verified" before password check, timing differences | Same 202 for signup/resend/reset; one generic login error; bcrypt runs against a dummy hash for unknown emails; emails sent async so timing doesn't differ | `AuthenticationService`, `EmailService` |
| 7 | Medium | No login brute-force protection | 10 failures → 15-minute lock (same generic error) | `AuthenticationService.login` |
| 8 | Medium | Codes stored in plain text, compared with `String.equals` | HMAC-SHA256 with a server-side pepper; constant-time compare | `CodeService`, `Secrets` |
| 9 | Medium | JWTs couldn't be revoked; logout/password change left old tokens valid | 15-min access tokens carry a token version checked against the DB on every request; rotating refresh tokens with reuse detection | `JwtService`, `JwtAuthenticationFilter`, `RefreshTokenService` |
| 10 | Medium | Exception messages returned to clients (`IllegalArgumentException.getMessage()`) | Only curated `ApiException` messages are returned; everything else is a generic 500; Spring error details disabled | `GlobalExceptionHandler`, `application.properties` |
| 11 | Medium | Supabase tables would land in `public`, readable through the anon key/PostgREST unless RLS was set up | Dedicated `app` schema not exposed by the Data API; no grants to `anon`/`authenticated`; RLS forced on every table; least-privilege `reminder_api` role with no DDL | `db/schema.sql` |
| 12 | Low | jjwt 0.11.5 deprecated API, no `iss`/`aud`, subject = email | jjwt 0.12.6, explicit HS256, required `iss`, `aud`, `typ`; subject = random UUID; key length checked at startup | `JwtService` |
| 13 | Low | No input validation | Bean Validation on every DTO; password policy (10–72 chars, bcrypt byte limit, common-password list); UUID-typed path variables | `dto/*`, `PasswordPolicy` |
| 14 | Low | `/users/me` returned the JPA entity | Returns a DTO with only safe fields | `UserDtos.UserResponse` |
| 15 | Low | CORS bean with `http://localhost` and a placeholder origin | CORS disabled; native app only, so browsers on other sites can't call the API | `SecurityConfiguration` |
| 16 | Low | Gmail host/port hardcoded, STARTTLS optional | Configurable SMTP; STARTTLS required (or implicit TLS on 465); timeouts | `EmailConfiguration` |
| 17 | Low | Usernames had to be unique (signup leaked which usernames exist) | Display name only; sign-in is by email | `User` |
| 18 | Info | No request size limits | 32 KB body cap, chunked bodies rejected, JSON-only, Tomcat header/timeout limits | `RequestGuardFilter`, `application.properties` |

## New attack surface (AI and tutorials) and its controls

| Threat | Control |
| --- | --- |
| Using the app as a free chatbot / GPU abuse | Scope pre-filter, forced output schema, per-user and global quotas, consent gate, 1 concurrent generation (503 when busy) |
| Prompt injection to leak data | Model gets one task and public web text; no history, no secrets in the prompt; the only tools are search and reading search results |
| SSRF: steering the page reader at the homelab or cloud metadata | Page reader accepts only URLs returned by web_search in the same request; https/443 only; every resolved IP must be public (blocks RFC 1918, loopback, link-local/169.254, CGNAT/Tailscale, ULA, reserved); internal-looking hostnames refused; redirects re-checked; NetworkPolicy blocks private ranges anyway |
| Indirect prompt injection from web pages | Web text is marked as untrusted data; research and answer run as separate conversations; the answer phase has no tools; output is schema-forced and validated |
| Exfiltration through tool calls | Model can't build URLs (exact search-result URLs only); search queries contain at most the user's own task text |
| Direct access to Ollama/SearXNG (no auth) | ClusterIP only, no Ingress; NetworkPolicy allows only the API pod; default-deny for the namespace |
| Malicious or hallucinated links | Model never outputs URLs; validator drops any; links built from validated YouTube IDs; iOS client re-checks host is YouTube |
| Dangerous instructions | High-risk keyword list + model scope rule → fixed "hire a pro" card; safety note always present |
| Reading/overwriting another user's tutorial (IDOR) | Owner ID always comes from the token; every query is `WHERE user_id = ? AND task_id = ?`; no lookup by tutorial ID alone |
| Storage abuse | 500 tutorials per user, field length caps, DB check constraints, 20 reports/day |
| Key theft | No AI key exists; the optional YouTube key lives only in the server's environment, never in the app, repo, logs or responses |
| GPU exhaustion | 20/user/day, 500/day globally, cache, `num_predict` cap, research time budget, one generation at a time |
| Separator injection in stored lists | Control characters stripped from every stored string before joining |
| Sync: overwriting another user's reminders with a guessed task UUID | Rows keyed by (user_id, task_id); every sync query is filtered by the token's user id |
| Sync: storage abuse | 300 tasks/call, 2,000 reminders and 100 categories per account, field length caps, 512 KB body cap on `/api/sync` only, 60 syncs/minute |
| Sync: a device with a wrong clock always "wins" | Edit times more than 5 min in the future are clamped to now |
| Tutorial queue flooding | 10 requests/min per user, daily quota checked before queueing, 100-job queue cap (`AI_BUSY` beyond), duplicate pending requests collapsed |
| Shared phone: the next user inherits the previous user's reminders | Sign-out offers to remove the account's reminders and tutorials from the phone |

## Deployment hardening

- Container: distroless, no shell, non-root UID 65532, read-only root filesystem, all capabilities dropped, `seccomp: RuntimeDefault`, no service-account token, namespace enforces Pod Security "restricted".
- Network: default-deny for the namespace. API: in from Traefik only; out to Ollama, SearXNG and the public internet on 443/5432/587/465. Ollama and SearXNG: in from the API only; out to the public internet only (model downloads / search engines). Private ranges (10/8, 172.16/12, 192.168/16, 100.64/10) are blocked for every pod, so nothing here can reach the NAS, Proxmox or the k8s API.
- Ollama runs non-root with a read-only root filesystem and only the GPU device; SearXNG non-root, SafeSearch strict, limiter off because it's internal only.
- Secrets: `.env` and `*.secret.yaml` are git-ignored at the repo and module level; the k8s Secret is created from the local file and never committed.
- Logging: no passwords, codes, tokens, task text, search queries, fetched pages, email addresses or API URLs (the YouTube URL contains the key) are logged.

## Residual risks and limits

- **Not compiled yet.** The Spring wiring was written without a Maven build available. Build it and run the unit tests before deploying.
- **Rate limits are per process.** Fine at 1 replica (the Deployment pins `replicas: 1`). To scale out, move counters to Redis or rely on Cloudflare rate-limiting rules. DB-backed limits (lockout, code attempts, AI quotas) are already global.
- **Lockout can be triggered by others.** An attacker who knows an email can keep that account locked by failing logins. It's temporary (15 min) and the per-IP limit slows it; Cloudflare WAF rules help further.
- **Pending-password overwrite.** An attacker can keep re-signing-up a victim's unverified email, which replaces the pending password and delays the victim's verification. They can never activate the account. Rate limits bound it.
- **Forwarded-IP trust.** `CLIENT_IP_HEADER` is trusted from any private-range peer. Only expose the service through Cloudflare Tunnel; a device on your LAN could otherwise spoof its IP for rate limiting.
- **Gmail SMTP.** Gmail send limits and Apple private-relay delivery are weak; use your own domain with a transactional provider (SPF/DKIM) before launch.
- **No Sign in with Apple yet.** Needed if you ever add Google/other social login (App Store 4.8).
- **Prompt injection is mitigated, not impossible.** Worst case is an odd but plain-text, link-free guide for the attacker's own task, or a wasted GPU slot.
- **Search engines see queries.** Model search queries (derived from task titles) leave the cluster through SearXNG. Covered by the consent text; turn off with `SEARCH_ENABLED=false`.
- **DNS rebinding window.** The page reader resolves DNS for its check, and Java resolves again on connect. The NetworkPolicy blocks private ranges at the packet level, and in-cluster services only listen on non-443 ports, so a rebind gains nothing. Keep the NetworkPolicy applied.
- **SearXNG upstream blocking.** Search engines sometimes rate-limit or captcha SearXNG. The pipeline then continues without research (and videos fall back to a YouTube search link).
- **Images use `:latest` in `deploy/k8s`.** Production pins Ollama, SearXNG and Postgres tags in its overlay; pin them here too.
- **Known CVEs patched only at build time.** Production overrides Tomcat to 11.0.29 and the distroless base to `java21-debian13` because the versions in `main` have fixable CRITICAL CVEs. Move both into `User/pom.xml` and `User/Dockerfile` (see [README › Production deployment](README.md#production-deployment)).

## Ops checklist before going public

- [ ] `./mvnw package` passes; unit tests pass
- [ ] `schema.sql` applied; `app` not in exposed schemas; `reminder_api` password set and not saved anywhere in Supabase snippets
- [ ] Secrets generated fresh (`openssl rand -base64 48`), stored only in `.env` + the k8s Secret
- [ ] GPU visible to k3s (`nvidia.com/gpu` on the node); model pulled; Ollama and SearXNG have no Ingress
- [ ] YouTube key (if used) restricted to the YouTube Data API
- [ ] Image built and pinned by digest; NetworkPolicy applied and Traefik label confirmed
- [ ] Only reachable through Cloudflare Tunnel; `CLIENT_IP_HEADER=CF-Connecting-IP`
- [ ] Cloudflare WAF rate-limit rule on `/auth/*` (e.g. 20/min/IP) as an extra layer
- [ ] Supabase: enable point-in-time recovery or daily backups; turn on database SSL enforcement
- [ ] In-cluster Postgres: check the `db-backup` CronJob succeeds (`kubectl -n reminder-app get jobs`), copy backups off the node (NAS), and test a restore once
- [ ] In-cluster Postgres has no Ingress/NodePort and only the API, `db-init` and `db-backup` pods may connect (NetworkPolicy `postgres`); the API logs in as `reminder_api`, never as the superuser
- [ ] Rotate `JWT_SECRET`, `CODE_PEPPER`, `SEARXNG_SECRET`, DB password and API keys if any of them ever lands in git, chat or logs
