#!/usr/bin/env python3
"""Download free plugins from Modrinth for the integration test and verify them.

For each project the newest file for the given Minecraft version is used
(any loader of paper, bukkit or spigot), checked against the SHA-512 that
Modrinth publishes. A list of what was downloaded goes to plugins.json.

  python3 download_plugins.py --minecraft 1.21.11 --dest SERVER/plugins luckperms coreprotect worldedit worldguard chunky
"""
import argparse
import hashlib
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request

API = "https://api.modrinth.com/v2"
USER_AGENT = ("minecraft-server-optimizer-ci/1.0 "
              "(+https://github.com/Claniel/minecraft-server-optimizer)")
LOADERS = ["paper", "bukkit", "spigot"]


def get_json(url):
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            return json.load(resp)
    except urllib.error.HTTPError as exc:
        raise SystemExit(f"error: {url} answered HTTP {exc.code}")
    except urllib.error.URLError as exc:
        raise SystemExit(f"error: could not reach {url}: {exc.reason}")


def pick(slug, minecraft):
    query = urllib.parse.urlencode({"loaders": json.dumps(LOADERS), "game_versions": json.dumps([minecraft])})
    versions = get_json(f"{API}/project/{slug}/version?{query}")
    if not versions:
        raise SystemExit(f"error: {slug} has no file for Minecraft {minecraft}")
    releases = [v for v in versions if v.get("version_type") == "release"]
    return (releases or versions)[0]


def download(url, dest, sha512):
    digest = hashlib.sha512()
    tmp = dest + ".part"
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=300) as resp, open(tmp, "wb") as out:
        while True:
            chunk = resp.read(1 << 16)
            if not chunk:
                break
            digest.update(chunk)
            out.write(chunk)
    if digest.hexdigest() != sha512:
        os.remove(tmp)
        raise SystemExit(f"error: sha512 mismatch for {url}")
    os.replace(tmp, dest)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--minecraft", required=True)
    ap.add_argument("--dest", required=True)
    ap.add_argument("projects", nargs="+")
    args = ap.parse_args(argv)
    os.makedirs(args.dest, exist_ok=True)
    got = []
    for slug in args.projects:
        version = pick(slug, args.minecraft)
        files = [f for f in version["files"] if f.get("primary")] or version["files"][:1]
        f = files[0]
        download(f["url"], os.path.join(args.dest, f["filename"]), f["hashes"]["sha512"])
        got.append({"project": slug, "version": version["version_number"], "type": version.get("version_type"),
                    "file": f["filename"]})
        print(f"{slug} {version['version_number']} ({version.get('version_type')}): {f['filename']}")
    with open(os.path.join(args.dest, "..", "plugins.json"), "w", encoding="utf-8") as fh:
        json.dump(got, fh, indent=2)
        fh.write("\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
