#!/usr/bin/env python3
"""Download a Minecraft server jar from the official APIs and verify it.
Copied from github.com/Claniel/minecraft-server-agent-skills (MIT) to fetch the test servers.

Supported projects:
  paper, folia, velocity  -> PaperMC Fill API v3 (https://fill.papermc.io)
  purpur                  -> Purpur API v2 (https://api.purpurmc.org)

By default the newest version that has a STABLE build is used, because the
PaperMC team only supports stable builds. The jar is checked against the
published SHA-256 (MD5 for Purpur, the only hash that API publishes).

Next to the jar the script writes server-meta.json with the version, build,
minimum Java version and the JVM flags the API recommends for that version.
start.sh reads that file.

Only the Python standard library is used.

Examples:
  python3 download_server.py                       # latest stable Paper
  python3 download_server.py --version 1.21.11     # newest stable build of 1.21.11
  python3 download_server.py --project purpur --version 26.3
  python3 download_server.py --project velocity --dest proxy
  python3 download_server.py --list                # show versions and channels
"""
import argparse
import hashlib
import json
import os
import sys
import urllib.error
import urllib.request

FILL = "https://fill.papermc.io/v3/projects"
PURPUR = "https://api.purpurmc.org/v2/purpur"
USER_AGENT = ("minecraft-server-optimizer-ci/1.0 "
              "(+https://github.com/Claniel/minecraft-server-optimizer)")
FILL_PROJECTS = ("paper", "folia", "velocity")


def get_json(url):
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT,
                                               "Accept": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            return json.load(resp)
    except urllib.error.HTTPError as exc:
        body = exc.read()[:300].decode(errors="replace")
        raise SystemExit(f"error: {url} answered HTTP {exc.code}: {body}")
    except urllib.error.URLError as exc:
        raise SystemExit(f"error: could not reach {url}: {exc.reason}")


def fill_versions(project):
    """All versions of a Fill project, newest first."""
    data = get_json(f"{FILL}/{project}")
    out = []
    for group in data["versions"].values():
        out.extend(group)
    return out


def fill_pick(project, version, channel):
    """Return (version, build dict) for a Fill project."""
    wanted = None if channel == "any" else channel.upper()
    if version in ("latest", "latest-stable"):
        candidates = fill_versions(project)
        if version == "latest":
            candidates = candidates[:1]
    else:
        candidates = [version]
    for ver in candidates:
        builds = get_json(f"{FILL}/{project}/versions/{ver}/builds")
        if isinstance(builds, dict) and builds.get("error"):
            raise SystemExit(f"error: {project} {ver}: {builds.get('message', builds['error'])}")
        for build in builds:  # newest first
            if wanted is None or build.get("channel") == wanted:
                return ver, build
        if version not in ("latest", "latest-stable"):
            channels = sorted({b.get("channel") for b in builds})
            raise SystemExit(
                f"error: {project} {ver} has no {wanted} build (channels: {', '.join(channels)}). "
                "Use --channel any to accept an experimental build.")
    raise SystemExit(f"error: no {wanted or 'matching'} build found for {project}")


def fill_java(project, ver):
    info = get_json(f"{FILL}/{project}/versions/{ver}").get("version", {})
    java = info.get("java", {})
    return (java.get("version", {}).get("minimum"),
            java.get("flags", {}).get("recommended", []),
            info.get("support", {}).get("status"))


def purpur_pick(version):
    if version in ("latest", "latest-stable"):
        project = get_json(PURPUR)
        current = (project.get("metadata") or {}).get("current")
        # "current" is the version the Purpur team marks as the main one.
        version = current if version == "latest-stable" and current else project["versions"][-1]
    data = get_json(f"{PURPUR}/{version}/latest")
    if data.get("result") != "SUCCESS":
        raise SystemExit(f"error: latest Purpur build for {version} did not succeed")
    return version, data


def download(url, dest, algo, expected):
    tmp = dest + ".part"
    digest = hashlib.new(algo)
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=300) as resp, open(tmp, "wb") as out:
        while True:
            chunk = resp.read(1 << 16)
            if not chunk:
                break
            digest.update(chunk)
            out.write(chunk)
    if expected and digest.hexdigest().lower() != expected.lower():
        os.remove(tmp)
        raise SystemExit(f"error: {algo} mismatch for {url}: got {digest.hexdigest()}, expected {expected}")
    os.replace(tmp, dest)
    return digest.hexdigest()


def cmd_list(project):
    if project == "purpur":
        for ver in reversed(get_json(PURPUR)["versions"][-12:]):
            print(ver)
        return
    for ver in fill_versions(project)[:12]:
        builds = get_json(f"{FILL}/{project}/versions/{ver}/builds")
        channels = {}
        for b in builds:
            channels.setdefault(b.get("channel"), b.get("id"))
        print(f"{ver:12} " + ", ".join(f"{c} #{i}" for c, i in channels.items()))


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--project", default="paper", choices=FILL_PROJECTS + ("purpur",))
    ap.add_argument("--version", default="latest-stable",
                    help="a Minecraft version (26.3, 1.21.11), latest-stable (default) or latest")
    ap.add_argument("--channel", default="STABLE",
                    help="STABLE (default), BETA, ALPHA or any (Paper, Folia, Velocity only)")
    ap.add_argument("--dest", default=".", help="directory to save into (default: current)")
    ap.add_argument("--name", default=None, help="jar file name (default: server.jar, proxy.jar for velocity)")
    ap.add_argument("--list", action="store_true", help="list recent versions and exit")
    ap.add_argument("--dry-run", action="store_true", help="print what would be downloaded")
    args = ap.parse_args(argv)

    if args.list:
        cmd_list(args.project)
        return 0

    os.makedirs(args.dest, exist_ok=True)
    name = args.name or ("proxy.jar" if args.project == "velocity" else "server.jar")
    jar_path = os.path.join(args.dest, name)

    if args.project == "purpur":
        ver, build = purpur_pick(args.version)
        build_id = build["build"]
        url = f"{PURPUR}/{ver}/{build_id}/download"
        algo, expected = "md5", build.get("md5")
        channel = "STABLE"
        java_min, flags, support = None, [], None
        # Purpur follows Paper, so the Paper API knows the Java needs of the same version.
        try:
            java_min, flags, support = fill_java("paper", ver)
        except SystemExit:
            pass
    else:
        ver, build = fill_pick(args.project, args.version, args.channel)
        build_id = build["id"]
        dl = build["downloads"]["server:default"]
        url, algo, expected = dl["url"], "sha256", dl["checksums"]["sha256"]
        channel = build.get("channel")
        java_min, flags, support = fill_java(args.project, ver)

    print(f"{args.project} {ver} build {build_id} ({channel})")
    if channel != "STABLE":
        print("warning: this is not a STABLE build. Back up your world before running it.", file=sys.stderr)
    if support == "UNSUPPORTED":
        print(f"warning: {ver} is no longer supported upstream. Consider a newer version.", file=sys.stderr)
    if args.dry_run:
        print(url)
        return 0

    digest = download(url, jar_path, algo, expected)
    meta = {
        "project": args.project,
        "version": ver,
        "build": build_id,
        "channel": channel,
        "jar": name,
        algo: digest,
        "java_minimum": java_min,
        "jvm_flags": flags,
        "source": url,
    }
    with open(os.path.join(args.dest, "server-meta.json"), "w", encoding="utf-8") as fh:
        json.dump(meta, fh, indent=2)
        fh.write("\n")
    print(f"saved {jar_path} ({algo} {digest[:16]}...)")
    if java_min:
        print(f"needs Java {java_min} or newer")
    return 0


if __name__ == "__main__":
    sys.exit(main())
