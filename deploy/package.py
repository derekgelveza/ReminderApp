#!/usr/bin/env python3
"""
Packages the Reminder API stack (API + Postgres + Ollama on the GPU + SearXNG) for the k3s
cluster at a hostname of your choice, e.g.:

    python deploy/package.py --host reminder.howellsas.com --image ghcr.io/chevvyy/reminder-api --push

What it does, in order:
  1. Checks the hostname isn't already in use (DNS, an HTTPS probe, and the cluster's
     Ingress/IngressRoute hosts when kubectl works). Stops if it is, unless --force.
  2. Builds the API image (docker) and pushes it (--push) or saves a tarball for
     `k3s ctr images import` (--tar). --no-build skips this.
  3. Renders deploy/dist/reminder-app.yaml: every manifest with your hostname, image tag
     and model filled in. Import it in Rancher (Import YAML) or `kubectl apply -f` it.
  4. Renders deploy/dist/reminder-secrets.yaml from User/.env. Missing random secrets
     (JWT_SECRET, CODE_PEPPER, SEARXNG_SECRET, and for the in-cluster database
     PG_SUPERUSER_PASSWORD and PG_APP_PASSWORD) are generated and saved into User/.env.
     deploy/dist/ and User/.env are git-ignored: never commit them.

Database (--db):
  cluster  (default) Postgres runs in the cluster. The schema is applied automatically by
           a Job, and a nightly CronJob backs it up. With --mirror-supabase, that CronJob
           also copies the data into the Supabase database in DB_URL/DB_USERNAME/DB_PASSWORD,
           keeping Supabase as a ready secondary.
  supabase The API uses Supabase directly (DB_URL/DB_USERNAME/DB_PASSWORD), as before.
           Use this to fail over to the secondary if the cluster database is unavailable.
  5. With --apply and a working kubectl: applies everything and waits for the rollout.

Only the Python 3 standard library is needed. Docker is needed unless --no-build.
"""
import argparse
import base64
import hashlib
import json
import os
import re
import secrets
import shutil
import socket
import ssl
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
K8S = ROOT / "deploy" / "k8s"
DIST = ROOT / "deploy" / "dist"
USER_DIR = ROOT / "User"
ORDER = ["namespace.yaml", "configmap.yaml", "networkpolicy.yaml", "ollama.yaml", "ollama-pull.yaml",
         "searxng.yaml", "postgres.yaml", "db-init.yaml", "db-backup.yaml", "deployment.yaml", "service.yaml",
         "ingress.yaml"]
CLUSTER_DB_FILES = {"postgres.yaml", "db-init.yaml", "db-backup.yaml"}
SUPABASE_KEYS = ["DB_URL", "DB_USERNAME", "DB_PASSWORD"]
MAIL_KEYS = ["MAIL_USERNAME", "MAIL_PASSWORD"]
GENERATED = {"JWT_SECRET": 48, "CODE_PEPPER": 48}
CLUSTER_GENERATED = ["PG_SUPERUSER_PASSWORD", "PG_APP_PASSWORD"]
CLUSTER_DB_URL = "jdbc:postgresql://postgres:5432/reminder"
JDBC_RE = re.compile(r"^jdbc:postgresql://([^/:?]+)(?::(\d+))?/([^?]+)")
SCHEMA = USER_DIR / "db" / "schema.sql"
HOST_RE = re.compile(r"^(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$")
IMAGE_RE = re.compile(r"^[a-z0-9]+([._/-][a-z0-9]+)*(:[0-9]+)?(/[a-z0-9]+([._-][a-z0-9]+)*)*$")
MODEL_RE = re.compile(r"^[a-zA-Z0-9._-]+(:[a-zA-Z0-9._-]+)?$")


def rel(path):
    try:
        return str(Path(path).resolve().relative_to(ROOT))
    except ValueError:
        return str(path)


def say(msg):
    print(f"[package] {msg}")


def fail(msg):
    print(f"[package] ERROR: {msg}", file=sys.stderr)
    sys.exit(1)


def run(cmd, check=True, capture=False):
    say("$ " + " ".join(cmd))
    return subprocess.run(cmd, check=check, text=True, capture_output=capture)


def have(tool):
    return shutil.which(tool) is not None


# ---------------------------------------------------------------- 1. hostname check

def kubectl_hosts():
    """Hosts routed by Ingresses and Traefik IngressRoutes, with their namespaces. None if kubectl can't reach the cluster."""
    if not have("kubectl"):
        return None
    found = {}
    try:
        out = subprocess.run(["kubectl", "get", "ingress", "-A", "-o", "json"], text=True,
                             capture_output=True, timeout=20)
        if out.returncode != 0:
            return None
        for item in json.loads(out.stdout).get("items", []):
            ns = item["metadata"]["namespace"]
            for rule in item.get("spec", {}).get("rules", []) or []:
                if rule.get("host"):
                    found.setdefault(rule["host"].lower(), set()).add(ns)
        out = subprocess.run(["kubectl", "get", "ingressroute", "-A", "-o", "json"], text=True,
                             capture_output=True, timeout=20)
        if out.returncode == 0:
            for item in json.loads(out.stdout).get("items", []):
                ns = item["metadata"]["namespace"]
                for route in item.get("spec", {}).get("routes", []) or []:
                    for host in re.findall(r"Host\(`([^`]+)`\)", route.get("match", "")):
                        found.setdefault(host.lower(), set()).add(ns)
    except (subprocess.SubprocessError, ValueError, KeyError):
        return None
    return found


def check_host(host, force):
    problems = []
    try:
        addrs = sorted({a[4][0] for a in socket.getaddrinfo(host, 443)})
        say(f"DNS: {host} resolves to {', '.join(addrs)}")
        dns = True
    except socket.gaierror:
        say(f"DNS: {host} has no record yet (expected for a new hostname)")
        dns = False

    if dns:
        try:
            req = urllib.request.Request(f"https://{host}/", method="GET", headers={"User-Agent": "reminder-packager"})
            with urllib.request.urlopen(req, timeout=8, context=ssl.create_default_context()) as resp:
                problems.append(f"https://{host}/ already answers (HTTP {resp.status})")
        except urllib.error.HTTPError as e:
            # 404/502/503/530 from Cloudflare or Traefik = nothing is routed there yet.
            if e.code not in (404, 502, 503, 521, 522, 523, 530):
                problems.append(f"https://{host}/ already answers (HTTP {e.code})")
            else:
                say(f"HTTPS: https://{host}/ returns {e.code}: nothing routed there")
        except (urllib.error.URLError, socket.timeout, ssl.SSLError, ConnectionError) as e:
            say(f"HTTPS: no service at https://{host}/ ({type(e).__name__})")

    hosts = kubectl_hosts()
    if hosts is None:
        say("Cluster: kubectl can't reach the cluster from here; check Rancher › Ingresses for the host yourself")
    else:
        users = hosts.get(host, set()) - {"reminder-app"}
        if users:
            problems.append(f"{host} is already routed by an Ingress in namespace(s): {', '.join(sorted(users))}")
        else:
            say(f"Cluster: no other Ingress uses {host}")

    if problems:
        for p in problems:
            say("IN USE: " + p)
        if not force:
            fail("pick an unused hostname, or pass --force if this is a previous deploy of this app")
        say("--force given: continuing anyway")


# ---------------------------------------------------------------- 2. image

def image_tag():
    try:
        sha = subprocess.run(["git", "-C", str(ROOT), "rev-parse", "--short", "HEAD"], text=True,
                             capture_output=True, check=True).stdout.strip()
        dirty = subprocess.run(["git", "-C", str(ROOT), "status", "--porcelain", "--", "User"], text=True,
                               capture_output=True).stdout.strip()
        return sha + ("-dirty" + time.strftime("%Y%m%d%H%M%S") if dirty else "")
    except (subprocess.SubprocessError, FileNotFoundError):
        return time.strftime("%Y%m%d%H%M%S")


def build(image, tag, push, tar):
    if not have("docker"):
        fail("docker isn't installed; install it or pass --no-build with an image that already exists")
    ref = f"{image}:{tag}"
    run(["docker", "build", "-t", ref, str(USER_DIR)])
    if push:
        run(["docker", "push", ref])
    if tar:
        DIST.mkdir(parents=True, exist_ok=True)
        out = DIST / f"reminder-api-{tag}.tar"
        run(["docker", "save", "-o", str(out), ref])
        say(f"Saved {out.name}. On the node that runs the API: sudo k3s ctr images import {out.name}")
    return ref


# ---------------------------------------------------------------- 3. manifests

def schema_configmap():
    body = SCHEMA.read_text(encoding="utf-8").replace("\t", "    ")
    lines = ["apiVersion: v1", "kind: ConfigMap", "metadata:", "  name: db-schema", "  namespace: reminder-app",
             "data:", "  schema.sql: |"]
    lines += [("    " + line) if line.strip() else "" for line in body.splitlines()]
    return "# ---- db-schema (rendered from User/db/schema.sql)\n" + "\n".join(lines)


def render(host, ref, model, pull_secret, runtimeclass, db, init_hash):
    docs = []
    model_slug = re.sub(r"[^a-z0-9]+", "-", model.lower()).strip("-")[:40]
    for name in ORDER:
        if db != "cluster" and name in CLUSTER_DB_FILES:
            continue
        text = (K8S / name).read_text(encoding="utf-8")
        text = text.replace("REGISTRY/reminder-api:TAG", ref)
        text = text.replace("api.example.com", host)
        if name == "configmap.yaml":
            text = re.sub(r'AI_MODEL: "[^"]*"', f'AI_MODEL: "{model}"', text)
        if name == "ollama-pull.yaml":
            text = text.replace("name: ollama-pull-model", f"name: ollama-pull-{model_slug}")
            text = text.replace('{\\"model\\":\\"qwen3:8b\\",\\"stream\\":false}',
                                '{\\"model\\":\\"' + model + '\\",\\"stream\\":false}')
        if name == "db-init.yaml":
            text = text.replace("  name: db-init\n  namespace", f"  name: db-init-{init_hash}\n  namespace", 1)
            docs.append(schema_configmap())
        if name == "deployment.yaml" and pull_secret:
            text = text.replace("      automountServiceAccountToken: false",
                                f"      automountServiceAccountToken: false\n      imagePullSecrets:\n        - name: {pull_secret}", 1)
        docs.append(f"# ---- {name}\n" + text.strip())
    if runtimeclass:
        docs.insert(0, "# ---- runtimeclass-nvidia.yaml\n" + (K8S / "runtimeclass-nvidia.yaml").read_text(encoding="utf-8").strip())
    DIST.mkdir(parents=True, exist_ok=True)
    out = DIST / "reminder-app.yaml"
    out.write_text("\n---\n".join(docs) + "\n", encoding="utf-8")
    say(f"Wrote {rel(out)}")
    return out


# ---------------------------------------------------------------- 4. secrets

def read_env(path):
    values, lines = {}, []
    if path.exists():
        lines = path.read_text(encoding="utf-8").splitlines()
        for line in lines:
            m = re.match(r"^\s*([A-Z0-9_]+)\s*=\s*(.*)$", line)
            if m and not line.lstrip().startswith("#"):
                values[m.group(1)] = m.group(2).strip().strip('"').strip("'")
    return values, lines


def set_env_line(lines, key, val):
    for i, line in enumerate(lines):
        if re.match(rf"^\s*{key}\s*=", line):
            lines[i] = f"{key}={val}"
            return
    lines.append(f"{key}={val}")


def ensure_env(path, db, mirror):
    if not path.exists():
        example = USER_DIR / ".env.example"
        shutil.copyfile(example, path)
        say(f"Created {rel(path)} from .env.example")
    values, lines = read_env(path)
    added = []
    wanted = {**GENERATED, "SEARXNG_SECRET": 32}
    if db == "cluster":
        wanted.update({k: 32 for k in CLUSTER_GENERATED})
    for key, size in wanted.items():
        if values.get(key):
            continue
        # Hex for the database passwords and SearXNG: no characters that need quoting anywhere.
        hexed = key == "SEARXNG_SECRET" or key in CLUSTER_GENERATED
        val = secrets.token_hex(size) if hexed else base64.b64encode(secrets.token_bytes(size)).decode()
        values[key] = val
        set_env_line(lines, key, val)
        added.append(key)
    if added:
        path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        say(f"Generated {', '.join(added)} into {rel(path)} (keep this file private)")
    required = list(MAIL_KEYS)
    if db == "supabase" or mirror:
        required += SUPABASE_KEYS
    missing = [k for k in required if not values.get(k)]
    if missing:
        fail(f"fill in {', '.join(missing)} in {rel(path)} (see docs/server/README.md), then run again")
    if (db == "supabase" or mirror) and ("REGION" in values["DB_URL"] or "PROJECT_REF" in values["DB_USERNAME"]):
        fail(f"DB_URL/DB_USERNAME in {rel(path)} still have the .env.example placeholders; use your Supabase values")
    return values


def init_hash(values, db):
    """Names the schema Job after the schema and password, so a change makes a fresh Job."""
    if db != "cluster":
        return ""
    digest = hashlib.sha256(SCHEMA.read_bytes() + values["PG_APP_PASSWORD"].encode()).hexdigest()
    return digest[:10]


def yaml_str(value):
    return json.dumps(value)  # a JSON string is a valid double-quoted YAML scalar


def secret_doc(name, data):
    body = ["apiVersion: v1", "kind: Secret", "metadata:", f"  name: {name}", "  namespace: reminder-app",
            "type: Opaque", "stringData:"]
    return body + [f"  {k}: {yaml_str(v)}" for k, v in sorted(data.items())]


def render_secrets(values, db, mirror):
    values = dict(values)
    searx = values.pop("SEARXNG_SECRET")
    supabase = {k: values.get(k, "") for k in SUPABASE_KEYS}
    pg_super = values.pop("PG_SUPERUSER_PASSWORD", "")
    pg_app = values.pop("PG_APP_PASSWORD", "")
    if db == "cluster":
        # The API talks to the in-cluster Postgres; the Supabase values stay in User/.env
        # (and in postgres-env when mirroring), ready for --db supabase.
        values.update({"DB_URL": CLUSTER_DB_URL, "DB_USERNAME": "reminder_api", "DB_PASSWORD": pg_app})
    api_env = {k: v for k, v in values.items() if v != ""}  # blanks would override the ConfigMap
    body = secret_doc("reminder-api-env", api_env)
    if db == "cluster":
        pg = {"POSTGRES_PASSWORD": pg_super, "PG_APP_PASSWORD": pg_app}
        if mirror:
            m = JDBC_RE.match(supabase["DB_URL"])
            if not m:
                fail("DB_URL must look like jdbc:postgresql://host:5432/postgres?sslmode=require to mirror to Supabase")
            pg.update({"MIRROR_HOST": m.group(1), "MIRROR_PORT": m.group(2) or "5432", "MIRROR_DB": m.group(3),
                       "MIRROR_USER": supabase["DB_USERNAME"], "MIRROR_PASSWORD": supabase["DB_PASSWORD"]})
        body += ["---"] + secret_doc("postgres-env", pg)
    body += ["---", "apiVersion: v1", "kind: Secret", "metadata:", "  name: searxng-env", "  namespace: reminder-app",
             "type: Opaque", "stringData:", f"  SEARXNG_SECRET: {yaml_str(searx)}"]
    out = DIST / "reminder-secrets.yaml"
    out.write_text("# PRIVATE: generated from User/.env. Never commit or share this file.\n" + "\n".join(body) + "\n",
                   encoding="utf-8")
    try:
        os.chmod(out, 0o600)
    except OSError:
        pass
    say(f"Wrote {rel(out)} (private)")
    return out


# ---------------------------------------------------------------- 5. apply

def apply(app_yaml, secrets_yaml, db, job_hash):
    if not have("kubectl"):
        fail("--apply needs kubectl; otherwise import the two files in Rancher (secrets first)")
    run(["kubectl", "apply", "-f", str(K8S / "namespace.yaml")])
    run(["kubectl", "apply", "-f", str(secrets_yaml)])
    run(["kubectl", "apply", "-f", str(app_yaml)])
    if db == "cluster":
        run(["kubectl", "-n", "reminder-app", "rollout", "status", "statefulset/postgres", "--timeout=300s"], check=False)
        run(["kubectl", "-n", "reminder-app", "wait", "--for=condition=complete", f"job/db-init-{job_hash}",
             "--timeout=300s"], check=False)
    for deploy in ("ollama", "searxng", "reminder-api"):
        run(["kubectl", "-n", "reminder-app", "rollout", "status", f"deploy/{deploy}", "--timeout=300s"], check=False)


def main():
    ap = argparse.ArgumentParser(description="Package the Reminder API stack for k3s at a hostname.")
    ap.add_argument("--host", required=True, help="public hostname, e.g. reminder.howellsas.com")
    ap.add_argument("--image", default="ghcr.io/chevvyy/reminder-api", help="image repository (no tag)")
    ap.add_argument("--tag", help="image tag (default: git commit)")
    mode = ap.add_mutually_exclusive_group()
    mode.add_argument("--push", action="store_true", help="build and push the image to the registry")
    mode.add_argument("--tar", action="store_true", help="build and save a tarball for k3s ctr images import")
    mode.add_argument("--no-build", action="store_true", help="use an existing image:tag")
    ap.add_argument("--model", default="qwen3:8b", help="Ollama model to pull and use")
    ap.add_argument("--env", default=str(USER_DIR / ".env"), help="env file with secrets (default User/.env)")
    ap.add_argument("--db", choices=["cluster", "supabase"], default="cluster",
                    help="primary database: in-cluster Postgres (default) or Supabase")
    ap.add_argument("--mirror-supabase", action="store_true",
                    help="with --db cluster: copy the data to Supabase nightly (secondary)")
    ap.add_argument("--pull-secret", help="imagePullSecret name, if the registry is private")
    ap.add_argument("--with-runtimeclass", action="store_true", help="also create the nvidia RuntimeClass")
    ap.add_argument("--apply", action="store_true", help="kubectl apply everything and wait for rollout")
    ap.add_argument("--force", action="store_true", help="continue even if the hostname looks in use")
    args = ap.parse_args()

    host = args.host.strip().lower().rstrip(".")
    if not HOST_RE.match(host):
        fail(f"'{args.host}' isn't a valid hostname")
    if not IMAGE_RE.match(args.image):
        fail(f"'{args.image}' isn't a valid image repository (lowercase, no tag)")
    if not MODEL_RE.match(args.model):
        fail(f"'{args.model}' isn't a valid model name")

    say(f"Target: https://{host}")
    check_host(host, args.force)

    tag = args.tag or image_tag()
    ref = f"{args.image}:{tag}"
    if args.push or args.tar:
        ref = build(args.image, tag, args.push, args.tar)
    elif not args.no_build:
        if have("docker"):
            ref = build(args.image, tag, False, False)
            say("Built locally only. Use --push (registry) or --tar (k3s import) so the cluster can get it.")
        else:
            say("docker not found: skipping build; the manifests point at " + ref)

    if args.mirror_supabase and args.db != "cluster":
        fail("--mirror-supabase only applies with --db cluster")
    say(f"Database: {'in-cluster Postgres' if args.db == 'cluster' else 'Supabase'}"
        + (" (nightly copy to Supabase)" if args.mirror_supabase else ""))
    values = ensure_env(Path(args.env), args.db, args.mirror_supabase)
    job_hash = init_hash(values, args.db)
    app_yaml = render(host, ref, args.model, args.pull_secret, args.with_runtimeclass, args.db, job_hash)
    secrets_yaml = render_secrets(values, args.db, args.mirror_supabase)

    if args.apply:
        apply(app_yaml, secrets_yaml, args.db, job_hash)

    if args.db == "cluster":
        db_step = ("Database: nothing to do; the db-init Job applies the schema. Backups run nightly to the\n"
                   "               postgres-backups volume" + (" and are copied to Supabase." if args.mirror_supabase
                                                               else "."))
    else:
        db_step = "Supabase: run User/db/schema.sql (safe to re-run), set the reminder_api password."
    print(f"""
Next steps for https://{host}
  1. {db_step}
  2. Cluster:  import deploy/dist/reminder-secrets.yaml, then deploy/dist/reminder-app.yaml
               (Rancher › Import YAML, or re-run with --apply). The GPU node needs the label
               gpu=nvidia and the NVIDIA device plugin (docs/server/README.md).
  3. Cloudflare Tunnel: add public hostname {host} -> your Traefik service
               (e.g. http://traefik.kube-system.svc.cluster.local:80).
  4. Check:    https://{host}/health  ->  {{"status":"ok"}}
  5. App:      set APIBaseURL in reminderapp-ios/AppInfo.plist to https://{host}
""")


if __name__ == "__main__":
    main()
