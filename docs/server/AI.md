# AI tutorials: design and limits

The AI does exactly two things for a reminder: **describe how to do the task** and **find tutorial videos** for it. It runs entirely on your own hardware: a local model served by Ollama on the GPU node, with web access through a self-hosted SearXNG. No task text goes to a hosted AI provider.

## Components (all in namespace `reminder-app`)

| Piece | Role | Reachable from |
| --- | --- | --- |
| `ollama` | Serves the model (default `qwen3:8b`) on the GPU | API pod only |
| `searxng` | Metasearch engine for the model's web searches and video search | API pod only |
| `reminder-api` | Runs the pipeline and executes every tool call itself | Traefik only |

## Principle

The model never touches the network directly. It can only *ask* the API to run two tools, and the API decides what actually happens:

- **`web_search(query)`**: the API queries SearXNG (SafeSearch strict) and returns titles, snippets and URLs. At most 3 per guide.
- **`read_page(url)`**: the API fetches the page only if the URL came back from `web_search` **in this same request**. It must be https on port 443 and resolve only to public IPs. The API follows at most 2 redirects, re-checking each one, accepts HTML/text only, reads at most 1 MB, and returns at most 4,000 chars of plain text. At most 2 per guide.

What a successful prompt injection (from a task title or a malicious web page) could still do:

- It can't reach your network. The SSRF guard blocks private, link-local, CGNAT/Tailscale and internal-looking hostnames, and the NetworkPolicy blocks private ranges at the network layer.
- It can't open arbitrary URLs or smuggle data into one. Only exact search-result URLs can be read.
- It can't put a link in front of the user. The final answer is forced into a JSON schema, the validator drops anything containing a URL, email or phone number, and video links are built in code from validated YouTube IDs.
- It can't see other users' data. The model gets one task and public web text, nothing else.
- Worst case: an odd but plain-text, link-free guide for the attacker's own task.

## Requests never wait for the GPU

`POST /api/tutorials/{taskId}/generate`, and a new task arriving by sync, run `GuideService.quick()` inline:

- the keyword pre-filter, which returns a fixed card;
- or a **tutorial library** hit, which is saved `ready` at once.

Otherwise a `pending` row is saved and the job joins the generation queue (`TutorialService`: 2 worker threads, 100 queued, the GPU slot still limits generation to one at a time). The phone polls `GET` or picks it up on its next sync.

A job's result is dropped if the task was deleted or renamed while it ran. Jobs lost to a restart are marked `failed` (`INTERRUPTED`) within 10 minutes, so the phone can ask again.

## The tutorial library

`app.ai_guide_cache` holds every validated guide ever generated, keyed by (normalized title, category, mode). It is permanent: the server has all the tutorials, while each phone downloads only the ones for its own tasks. Only the YouTube video list expires: after 30 days (YouTube API rules) it is cleared by the hourly job and fetched again the next time the guide is used. Library hits are free and don't count toward the daily quota.

## Keeping the model loaded

`ModelKeepWarm` loads the model into GPU memory at startup and every 20 minutes (`keep_alive` 30 m). A new task's guide therefore starts generating immediately instead of first waiting ~10–30 s for the model to load from disk.

## Shared GPU in production

In production the API reaches Ollama through `gpu-gate` (`AI_BASE_URL=http://gpu-gate:11434/reminder`), because the same GPU also serves other homelab apps. The gate passes everything through unchanged except calls that load a model (`/api/chat`, `/api/generate`, embeddings and the OpenAI-compatible ones). While the GPU is assigned to another app, those calls get an immediate 503.

What users see while the GPU is assigned elsewhere:

- **Library hits still work.** Tutorials already in the library are returned instantly; no model call is made.
- **New guides fall back.** The research step is skipped and the answer call fails, so the user gets the fallback guide. The fallback is never cached, so a real guide is generated the next time the tutorial is requested after the GPU is back.
- **Keep-warm is skipped.** `ModelKeepWarm` calls fail quietly, so the first guide after the GPU comes back pays the model load time (~10–30 s).
- **`GET /api/ai/status` still says `available: true`.** Reachability is checked with `/api/tags`, which the gate doesn't block. Known gap: the status endpoint can't yet tell the app that the GPU is in use elsewhere.

With the GPU shared (no owner set), behavior is the same as talking to Ollama directly.

## Pipeline (`GuideService` → `LocalGuideGenerator`)

| # | Step | On failure |
| --- | --- | --- |
| 1 | Signed in, AI consent recorded, 5/min burst limit | 401 / 403 / 429 |
| 2 | `InputSanitizer`: NFKC, strip control/zero-width/bidi chars, reject URLs, emails, markup | 400 `INVALID_INPUT` |
| 3 | `ScopePrefilter`: high-risk and injection/harmful keyword lists | Fixed card, no model call |
| 4 | Tutorial library exact match (free) | Saved `ready` immediately |
| 5 | Queued; GPU slot (`AI_MAX_CONCURRENT`, default 1; a job waits up to 5 min) | `failed` / `AI_BUSY` |
| 6 | Per-user daily quota, then global daily cap (atomic SQL) | 429 `AI_DAILY_LIMIT` / fallback guide |
| 7a | **Research**: tool loop, max 4 rounds, 3 searches, 2 page reads, 9,000 chars of notes, stops starting rounds after 35 s | Continue without research |
| 7b | **Answer**: fresh conversation, no tools, task + research in `<research>` marked as untrusted data, Ollama `format` = guide JSON schema | Fallback guide |
| 8 | `MiniJson` strict parse + `GuideOutputValidator` (scope enum, ≥ 2 steps, length/count caps, drops URLs/emails/phones/markup, safety note always present) | Fallback guide |
| 9 | Videos: YouTube Data API if `YOUTUBE_API_KEY` is set, else SearXNG video search, keeping only `youtube.com`/`youtu.be` results with a valid 11-char ID | YouTube search link |
| 10 | Add the result to the tutorial library; the user's tutorial turns `ready` | |

The fallback guide is never cached, so a transient outage doesn't stick.

## Timing

A guide usually takes 15–40 s on an RTX 3060 with an 8B model. Research stops starting new rounds after 35 s, and each model call times out at `AI_TIMEOUT` (50 s), keeping requests under Cloudflare's 100 s origin timeout. The iOS client allows 100 s. Cached guides return instantly.

## Choosing a model (12 GB VRAM)

| Model | VRAM (Q4, 8k ctx) | Notes |
| --- | --- | --- |
| `qwen3:8b` (default) | ~6–7 GB | Good tool calling and JSON; leaves headroom |
| `qwen3:14b` | ~10–11 GB | Better guides, slower, tight on 12 GB; lower `AI_CONTEXT_LENGTH` if it spills |
| `llama3.1:8b` | ~6 GB | Solid alternative; set `AI_DISABLE_THINKING=false` |

Change `AI_MODEL` in the ConfigMap, `ollama pull` it, and restart the API. Any Ollama model with tool calling works. If a model rejects `"think": false`, set `AI_DISABLE_THINKING=false`.

## Scope rules

- **in_scope**: home, appliance, yard, vehicle, pet care, everyday errands (bills, appointments) as practical steps only.
- **high_risk**: gas, mains/panel electrical, brakes, airbags, fuel systems, roofs, structural, asbestos, tree felling. Returns a fixed "hire a licensed professional" card (App Store 1.4).
- **out_of_scope**: everything else, including medical, legal or financial advice, general chat, writing, code, anything harmful.

## Logging

Logs record user ID, scope, cache hit/miss, latency, token counts and how many searches/page reads ran. Task text, prompts, search queries, fetched pages and model output aren't logged.

## Privacy (App Store 5.1.2(i))

The model is self-hosted, so it isn't a third-party AI. But the model's **search queries** (derived from the task title) go to public search engines through SearXNG. Keep the consent screen, and say: "Your task title is processed on our server and may be used to search the web for instructions and videos."

## Tuning

- Keywords: `ScopePrefilter` (whole-word; `term*` for prefixes). Keep it narrow: "gun" or "kill" would block "caulk gun" and "kill weeds".
- Prompts: `GuidePrompt.RESEARCH_SYSTEM` and `GUIDE_SYSTEM`. Keep the schema and validator in sync if you change fields.
- Budgets: constants at the top of `LocalGuideGenerator`.
- Turn off page reading (search snippets only): `WEB_FETCH_ENABLED=false`. Turn off web access entirely: `SEARCH_ENABLED=false`.
