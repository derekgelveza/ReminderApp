#!/usr/bin/env python3
"""
Packages the Reminder API stack (API + Ollama on the GPU + SearXNG) for the k3s cluster
at a hostname of your choice, e.g.:

    python deploy/package.py --host reminder.howellsas.com --image ghcr.io/chevvyy/reminder-api --push

What it does, in order:
  1. Checks the hostname isn't already in use (DNS, an HTTPS probe, and the cluster's
     Ingress/IngressRoute hosts when kubectl works). Stops if it is, unless --force.
  2. Builds the API image (docker) and pushes it (--push) or saves a tarball for
     `k3s ctr images import` (--tar). --no-build skips this.
  3. Renders deploy/dist/reminder-app.yaml: every manifest with your hostname, image tag
     and model filled in. Import it in Rancher (Import YAML) or `kubectl apply -f` it.
  4. Renders deploy/dist/reminder-secrets.yaml from User/.env. Missing random secrets
     (JWT_SECRET, CODE_PEPPER, SEARXNG_SECRET) are generated and saved into User/.env.
     deploy/dist/ and User/.env are git-ignored: never commit them.
  5. With --apply and a working kubectl: applies everything and waits for the rollout.

Only the Python 3 standard library is needed. Docker is needed unless --no-build.
"""
import argparse
import base64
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
         "searxng.yaml", "deployment.yaml", "service.yaml", "ingress.yaml"]
REQUIRED = ["DB_URL", "DB_USERNAME", "DB_PASSWORD", "MAIL_USERNAME", "MAIL_PASSWORD"]
GENERATED = {"JWT_SECRET": 48, "CODE_PEPPER": 48}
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

def render(host, ref, model, pull_secret, runtimeclass):
    docs = []
    model_slug = re.sub(r"[^a-z0-9]+", "-", model.lower()).strip("-")[:40]
    for name in ORDER:
        text = (K8S / name).read_text(encoding="utf-8")
        text = text.replace("REGISTRY/reminder-api:TAG", ref)
        text = text.replace("api.example.com", host)
        if name == "configmap.yaml":
            text = re.sub(r'AI_MODEL: "[^"]*"', f'AI_MODEL: "{model}"', text)
        if name == "ollama-pull.yaml":
            text = text.replace("name: ollama-pull-model", f"name: ollama-pull-{model_slug}")
            text = text.replace('{\\"model\\":\\"qwen3:8b\\",\\"stream\\":false}',
                                '{\\"model\\":\\"' + model + '\\",\\"stream\\":false}')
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


def ensure_env(path):
    if not path.exists():
        example = USER_DIR / ".env.example"
        shutil.copyfile(example, path)
        say(f"Created {rel(path)} from .env.example")
    values, lines = read_env(path)
    added = []
    for key, size in {**GENERATED, "SEARXNG_SECRET": 32}.items():
        if values.get(key):
            continue
        val = base64.b64encode(secrets.token_bytes(size)).decode() if key != "SEARXNG_SECRET" else secrets.token_hex(size)
        values[key] = val
        replaced = False
        for i, line in enumerate(lines):
            if re.match(rf"^\s*{key}\s*=", line):
                lines[i] = f"{key}={val}"
                replaced = True
        if not replaced:
            lines.append(f"{key}={val}")
        added.append(key)
    if added:
        path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        say(f"Generated {', '.join(added)} into {rel(path)} (keep this file private)")
    missing = [k for k in REQUIRED if not values.get(k)]
    if missing:
        fail(f"fill in {', '.join(missing)} in {rel(path)} (see docs/server/README.md), then run again")
    return values


def yaml_str(value):
    return json.dumps(value)  # a JSON string is a valid double-quoted YAML scalar


def render_secrets(values):
    searx = values.pop("SEARXNG_SECRET")
    api_env = {k: v for k, v in values.items() if v != ""}  # blanks would override the ConfigMap
    body = ["apiVersion: v1", "kind: Secret", "metadata:", "  name: reminder-api-env", "  namespace: reminder-app",
            "type: Opaque", "stringData:"]
    body += [f"  {k}: {yaml_str(v)}" for k, v in sorted(api_env.items())]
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

def apply(app_yaml, secrets_yaml):
    if not have("kubectl"):
        fail("--apply needs kubectl; otherwise import the two files in Rancher (secrets first)")
    run(["kubectl", "apply", "-f", str(K8S / "namespace.yaml")])
    run(["kubectl", "apply", "-f", str(secrets_yaml)])
    run(["kubectl", "apply", "-f", str(app_yaml)])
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

    app_yaml = render(host, ref, args.model, args.pull_secret, args.with_runtimeclass)
    secrets_yaml = render_secrets(ensure_env(Path(args.env)))

    if args.apply:
        apply(app_yaml, secrets_yaml)

    print(f"""
Next steps for https://{host}
  1. Supabase: run User/db/schema.sql (safe to re-run), set the reminder_api password.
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
