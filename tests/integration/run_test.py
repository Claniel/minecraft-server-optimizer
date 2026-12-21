#!/usr/bin/env python3
"""Integration test: a real server, the plugin, scan, apply, restart, rollback.

The server runs in a Docker container with 2 CPUs and 3 GB of memory, so the
plugin sees a real container limit and the report shows numbers chosen by the
test, not the details of the machine that runs it.

  1. first start: the plugin loads and /advisor scan writes JSON and Markdown
     reports with the findings this server should get
  2. /advisor apply all-recommended simulation-distance shows a preview and
     writes nothing; /advisor confirm writes the files and a backup
  3. the files changed only on the planned lines, comments are kept, and the
     values survive the server's own shutdown
  4. second start: no new errors, the applied findings are gone and the world
     really runs with the new simulation distance
  5. /advisor rollback + /advisor confirm puts back the exact bytes
  6. third start: no new errors, the findings are back

On Spigot (--scan-only) only step 1 runs and apply must refuse cleanly.

  python3 run_test.py SERVER_DIR OUT_DIR --image eclipse-temurin:21-jre --software paper [--plugins] [--scan-only] [--folia]

Results go to OUT_DIR with the runner's paths and machine details removed.
"""
import argparse
import difflib
import hashlib
import json
import os
import queue
import re
import shutil
import socket
import subprocess
import sys
import threading
import time

ANSI = re.compile(r"\x1b\[[0-9;]*[A-Za-z]")
CONTAINER = "optimizer-it"
HEAP = ["-Xms1G", "-Xmx2560M"]
CONFIGS = ["server.properties", "bukkit.yml", "spigot.yml", "config/paper-global.yml",
           "config/paper-world-defaults.yml", "purpur.yml", "world/paper-world.yml",
           "world_nether/paper-world.yml", "world_the_end/paper-world.yml"]
START_TIMEOUT = 900


class Server:
    """A server in a container, driven through its console."""

    def __init__(self, folder, image):
        self.folder = os.path.abspath(folder)
        self.lines = []
        subprocess.run(["docker", "rm", "-f", CONTAINER], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        cmd = ["docker", "run", "--rm", "-i", "--name", CONTAINER, "--hostname", "mc-test",
               "--cpus", "2", "--memory", "3g", "--user", f"{os.getuid()}:{os.getgid()}",
               "-e", "HOME=/tmp", "-v", f"{self.folder}:/server", "-w", "/server", image,
               "java", *HEAP, "-jar", "server.jar", "--nogui"]
        self.proc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                     text=True, encoding="utf-8", errors="replace", bufsize=1)
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        for raw in self.proc.stdout:
            line = ANSI.sub("", raw.rstrip("\n"))
            self.lines.append(line)
            print(line, flush=True)

    def send(self, command):
        print(f">>> {command}", flush=True)
        self.proc.stdin.write(command + "\n")
        self.proc.stdin.flush()

    def wait_for(self, pattern, timeout, start=0):
        rx = re.compile(pattern)
        deadline = time.time() + timeout
        seen = start
        while time.time() < deadline:
            while seen < len(self.lines):
                m = rx.search(self.lines[seen])
                seen += 1
                if m:
                    return m
            if self.proc.poll() is not None and seen >= len(self.lines):
                raise AssertionError(f"server exited while waiting for {pattern!r}")
            time.sleep(0.2)
        raise AssertionError(f"timed out after {timeout}s waiting for {pattern!r}")

    def ask(self, command, pattern, timeout=120):
        start = len(self.lines)
        self.send(command)
        return self.wait_for(pattern, timeout, start)

    def stop(self, timeout=180):
        if self.proc.poll() is None:
            self.send("stop")
            try:
                self.proc.wait(timeout)
            except subprocess.TimeoutExpired:
                subprocess.run(["docker", "rm", "-f", CONTAINER], stdout=subprocess.DEVNULL)
                raise AssertionError("server did not stop in time")
        check(self.proc.returncode == 0, f"the server stopped cleanly (exit code {self.proc.returncode})")


def check(condition, message):
    if not condition:
        raise AssertionError(message)
    print(f"ok: {message}", flush=True)


def sha(path):
    with open(path, "rb") as fh:
        return hashlib.sha256(fh.read()).hexdigest()


def hashes(folder):
    return {f: sha(os.path.join(folder, f)) for f in CONFIGS if os.path.isfile(os.path.join(folder, f))}


def read_bytes(folder, rel):
    with open(os.path.join(folder, rel), "rb") as fh:
        return fh.read()


def write_properties(folder):
    props = {
        "online-mode": "false",
        "server-port": "25565",
        "level-seed": "20260101",
        "spawn-protection": "0",
        "max-players": "30",
        "view-distance": "10",
        "simulation-distance": "10",
        "motd": "Optimizer integration test",
    }
    with open(os.path.join(folder, "server.properties"), "w", encoding="utf-8") as fh:
        fh.write("#Minecraft server properties\n")
        for k, v in props.items():
            fh.write(f"{k}={v}\n")
    with open(os.path.join(folder, "eula.txt"), "w", encoding="utf-8") as fh:
        fh.write("eula=true\n")


def property_value(folder, key):
    for line in read_bytes(folder, "server.properties").decode("latin-1").splitlines():
        if line.startswith(key + "="):
            return line.split("=", 1)[1].strip()
    return None


ERROR_LINE = re.compile(r"(ERROR|SEVERE)\]|Exception in |Could not (load|parse)|Failed to (load|parse)")
CONFIG_WORDS = ("paper-global", "paper-world", "spigot.yml", "bukkit.yml", "purpur.yml", "server.properties",
                "Configurate", "configuration")


def normalized_errors(lines):
    """Error lines of one start, without times and numbers, to compare starts."""
    out = set()
    for line in lines:
        if ERROR_LINE.search(line) or (" WARN]" in line and any(w in line for w in CONFIG_WORDS)):
            text = re.sub(r"^\[[0-9:]+ [A-Z]+\]: ", "", line)
            out.add(re.sub(r"\d+", "#", text))
    return out


def start(folder, image, label):
    server = Server(folder, image)
    server.wait_for(r"Done \([0-9.,]+s\)!", START_TIMEOUT)
    ready = server.wait_for(r"\[ServerOptimizer\] Ready on (.+?)\. Run /advisor scan\.", 5)
    print(f"ok: {label}: the plugin is ready on {ready.group(1)}", flush=True)
    return server


ARMOR_STANDS = 260


def build_lag(server):
    """A small, known amount of lag near spawn: a hopper floor and a crowd of armor stands.

    The chunks are force loaded, so they stay loaded with no players online (newer
    versions keep no spawn chunks loaded) and the scan has something real to count.
    """
    server.ask("forceload add 0 0 31 31", r"(?i)force ?load|marked|already", 30)
    server.ask("fill 0 120 0 15 120 7 hopper", r"(?i)filled|successfully", 30)
    for i in range(ARMOR_STANDS):
        server.send(f"summon armor_stand {1 + i % 14}.5 122 {1 + (i // 14) % 14}.5 {{NoGravity:1b,Invisible:0b}}")
    server.ask("execute if entity @e[type=armor_stand,limit=1]", r"(?i)test passed|count", 60)
    time.sleep(2)


def scan(server, folder, label):
    m = server.ask("advisor scan", r"Scan finished: (.*?)\. all-recommended: (\d+) settings\. Report: (\S+)", 300)
    report = os.path.join(folder, "plugins", "ServerOptimizer", "reports")
    with open(os.path.join(report, "latest.json"), encoding="utf-8") as fh:
        data = json.load(fh)
    with open(os.path.join(report, "latest.md"), encoding="utf-8") as fh:
        md = fh.read()
    print(f"ok: {label}: {m.group(1)}, all-recommended {m.group(2)}", flush=True)
    return data, md


def findings(data):
    return {f["id"]: f for f in data["findings"]}


def scrub(text, folder):
    """Remove runner paths and machine details."""
    for path in sorted({os.path.abspath(folder), os.path.realpath(folder), os.getcwd(), os.path.expanduser("~")},
                       key=len, reverse=True):
        if path and path != "/":
            text = text.replace(path, "<dir>")
    host = socket.gethostname()
    if host:
        text = text.replace(host, "<host>")
    text = re.sub(r"\bon (Linux|Windows|Mac OS X) [^\s)]+( \([^)]*\))?", r"on \1", text)
    text = re.sub(r"/home/[A-Za-z0-9_.-]+", "<home>", text)
    ip = re.compile(r"(?<![\w.+-])(\d{1,3}\.){3}\d{1,3}(?![\w.+/-])")
    out = []
    for line in text.split("\n"):
        # Java and library versions look like addresses (25.0.1.1); keep those lines as they are.
        if not re.search(r"(?i)java|jdk|temurin|\"version\"|\bversion\b", line):
            line = ip.sub(lambda m: m.group(0) if m.group(0).startswith(("127.", "0.0.0.0")) else "<ip>", line)
        out.append(line)
    return "\n".join(out)


def save(out, name, text, folder):
    with open(os.path.join(out, name), "w", encoding="utf-8") as fh:
        fh.write(scrub(text, folder))


def check_first_scan(data, md, args):
    f = findings(data)
    sw = data["server"]["key"]
    check(sw == args.software, f"the plugin detected {data['server']['software']} {data['server']['minecraft']}")
    check(data["java"]["feature"] == args.java, f"Java {data['java']['feature']} ({data['java']['vendor']})")
    jvm = data["jvm"]
    check(jvm["memory_source"] == "container" and jvm["memory_limit_mb"] == 3072,
          f"the container memory limit was found: {jvm['memory_limit_mb']} MB ({jvm['memory_source']})")
    check(jvm["cpus"] == 2, f"the CPU limit was found: {jvm['cpus']}")
    check(jvm["xmx_mb"] == 2560 and jvm["xms_mb"] == 1024, "the heap flags were read")
    check("jvm-heap-over-limit" in f and f["jvm-heap-over-limit"]["severity"] == "critical",
          "a 2560 MB heap in a 3 GB container is critical")
    check(len(data["start_scripts"]) == 3 and "-Xmx" in data["start_scripts"][0]["line"],
          "three start script lines were suggested")
    check("simulation-distance" in f and f["simulation-distance"]["changes"][0]["to"] == 6,
          "simulation-distance 10 gets the advice 6")
    check(data["profile"]["players"] == 30, "the profile follows max-players")
    for key in ("# Server scan report", "## Findings", "## Start script lines", "## Settings checked"):
        check(key in md, f"the Markdown report has '{key}'")
    statuses = {s["id"]: s["status"] for s in data["settings"]}
    check(statuses.get("simulation-distance") == "differs", "the settings table has simulation-distance")

    if args.scan_only:
        check("software-spigot" in f, "Spigot gets the advice to move to Paper or Purpur")
        check(all(x["apply"] is None for x in data["findings"]), "nothing can be applied on Spigot")
        check(not any(x.startswith("optimize-explosions") for x in f), "Paper settings are not suggested on Spigot")
    elif args.folia:
        configs = {c["file"] for x in data["findings"] if x["category"] == "config" for c in x["changes"]}
        check(configs == {"server.properties"},
              "Folia: only server.properties is matched (the guide has no Folia values for the other files)")
    else:
        check("optimize-explosions" in data["summary"]["all_recommended"],
              "optimize-explosions is in all-recommended")
        perf = data["performance"]
        if not args.folia:
            check(perf["tps_1m"] is not None and perf["mspt_mean"] is not None,
                  f"tick times from {perf['source']}: {perf['tps_1m']} TPS, {perf['mspt_mean']} ms")
    if args.software == "purpur":
        check(any(x.startswith("purpur-") for x in f), "Purpur settings are checked")
    if args.folia:
        check(all(not w["collected"] for w in data["worlds"]), "Folia: world stats are skipped, not read unsafely")
    else:
        world = next(w for w in data["worlds"] if w["name"] == "world")
        check(world["collected"] and world["loaded_chunks"] >= 4,
              f"world: {world['loaded_chunks']} chunks, {world['entities']} entities, "
              f"{world['block_entities']} block entities")
        check(world["entities_by_type"].get("armor_stand", 0) >= ARMOR_STANDS,
              f"{world['entities_by_type'].get('armor_stand', 0)} armor stands were counted")
        check(world["block_entities_by_type"].get("hopper", 0) >= 128,
              f"{world['block_entities_by_type'].get('hopper', 0)} hoppers were counted")
        check(world["worst_chunks"] and world["worst_chunks"][0]["top_entity"] == "armor_stand",
              "the most crowded chunk is the armor stand one")
        check(any(x.startswith("world-crowded-") for x in f), "the crowded chunk is a finding")
        check(any(x.startswith("world-hoppers-") for x in f), "the hopper chunk is a finding")
        if not args.scan_only:  # a Paper setting
            check("armor-stands-tick" in f and f["armor-stands-tick"]["changes"][0]["to"] is False,
                  "with this many armor stands, the advice turns off their ticking")
        check(world["simulation_distance"] == 10, "the world runs with simulation distance 10")
    if args.plugins:
        matched = {p["profile"] for p in data["plugins"]["matched"]}
        for p in ("luckperms", "coreprotect", "worldguard", "chunky"):
            check(p in matched, f"the {p} profile matched")
        check("WorldEdit" in data["plugins"]["unmatched"], "WorldEdit has no profile and is listed as unmatched")
        for fid in ("plugin-coreprotect-hopper-transactions", "plugin-worldguard-use-player-move-event",
                    "plugin-chunky-update-interval"):
            check(fid in f and f[fid]["apply"] is None, f"{fid} is reported as advice only")
    elif not args.scan_only and not args.folia:
        check("hopper-disable-move-event" in data["summary"]["all_recommended"],
              "no plugin listens to hopper moves, so the move event can be turned off")


def apply_flow(server, folder, out, args, first):
    applied_ids = list(first["summary"]["all_recommended"]) + ["simulation-distance"]
    before = hashes(folder)
    m = server.ask("advisor apply all-recommended simulation-distance",
                   r"Apply preview for CONSOLE: (\d+) changes in (\d+) files \((.*)\)\. Waiting for /advisor confirm\.")
    changes, files, ids = int(m.group(1)), int(m.group(2)), m.group(3).split(", ")
    check(sorted(ids) == sorted(set(applied_ids)), f"the preview has {len(ids)} findings, {changes} changes in {files} files")
    check(hashes(folder) == before, "nothing is written before /advisor confirm")
    diff_file = os.path.join(folder, "plugins", "ServerOptimizer", "pending", "console.diff")
    for _ in range(50):  # written off the main thread, right after the preview
        if os.path.isfile(diff_file):
            break
        time.sleep(0.2)
    time.sleep(0.5)
    with open(diff_file, encoding="utf-8") as fh:
        save(out, "apply-preview.diff", fh.read(), folder)

    old = {f: read_bytes(folder, f) for f in before}
    m = server.ask("advisor confirm", r"Applied (\d+) changes to (\d+) files \((.*)\)\. Backup (\S+)\. Restart")
    backup = m.group(4)
    check(int(m.group(1)) == changes and int(m.group(2)) == files, f"applied {changes} changes, backup {backup}")
    after = hashes(folder)
    changed = sorted(f for f in before if after[f] != before[f])
    check(len(changed) == files, f"exactly {files} files changed: {', '.join(changed)}")
    check(property_value(folder, "simulation-distance") == "6", "server.properties has simulation-distance=6")
    changed_lines = 0
    added = {}
    for f in changed:
        a = old[f].decode("latin-1").splitlines(keepends=True)
        b = read_bytes(folder, f).decode("latin-1").splitlines(keepends=True)
        check(len(a) == len(b), f"{f}: same number of lines")
        diff = [(x, y) for x, y in zip(a, b) if x != y]
        changed_lines += len(diff)
        comments_a = [x for x in a if x.lstrip().startswith("#")]
        comments_b = [x for x in b if x.lstrip().startswith("#")]
        check(comments_a == comments_b, f"{f}: all {len(comments_a)} comment lines kept")
        added[f] = [y for _, y in diff]
    check(changed_lines == changes, f"only the {changes} planned lines changed, every other byte is the same")
    return before, old, backup, added, applied_ids, changed


def run(args):
    folder, out = os.path.abspath(args.server_dir), os.path.abspath(args.out_dir)
    os.makedirs(out, exist_ok=True)
    write_properties(folder)
    summary = {"software": args.software, "java": args.java, "plugins": args.plugins, "steps": []}
    all_lines = []
    server = None
    try:
        server = start(folder, args.image, "first start")
        mark = len(server.lines)
        if not args.folia:
            build_lag(server)
        first, md = scan(server, folder, "first scan")
        save(out, "scan-1.json", json.dumps(first, indent=2) + "\n", folder)
        save(out, "scan-1.md", md, folder)
        check_first_scan(first, md, args)
        summary["first_scan"] = {"counts": first["summary"], "server": first["server"], "java": first["java"],
                                 "jvm": {k: first["jvm"][k] for k in ("xmx_mb", "gc", "memory_limit_mb", "cpus")},
                                 "performance": first["performance"],
                                 "findings": [[x["severity"], x["id"]] for x in first["findings"]]}
        baseline_errors = normalized_errors(server.lines[:mark])

        if args.scan_only:
            m = server.ask("advisor apply all-recommended", r"Apply works on Paper, Purpur and Folia\. On (\w+)")
            check(m.group(1) == "Spigot", "apply refuses cleanly on Spigot")
            summary["steps"].append("scan only")
            server.stop()
            all_lines += server.lines
            return summary

        before, old, backup, added, applied_ids, changed = apply_flow(server, folder, out, args, first)
        server.stop()
        all_lines += server.lines
        for f, lines in added.items():
            text = read_bytes(folder, f).decode("latin-1")
            check(all(line in text for line in lines), f"{f}: the new values survived the server's shutdown")

        server = start(folder, args.image, "second start (new values)")
        new_errors = normalized_errors(server.lines) - baseline_errors
        check(not new_errors, "the server started with the new values and no new errors" +
              ("" if not new_errors else ": " + "; ".join(sorted(new_errors))))
        second, md2 = scan(server, folder, "second scan")
        save(out, "scan-2.json", json.dumps(second, indent=2) + "\n", folder)
        f2 = findings(second)
        left = [i for i in applied_ids if i in f2]
        check(not left, "the applied findings are gone" + (f": {left}" if left else ""))
        if not args.folia:
            world = next(w for w in second["worlds"] if w["name"] == "world")
            check(world["simulation_distance"] == 6, "the world now runs with simulation distance 6")
        summary["second_scan"] = {"counts": second["summary"],
                                  "findings": [[x["severity"], x["id"]] for x in second["findings"]]}

        m = server.ask("advisor rollback", r"Rollback preview for CONSOLE: backup (\S+)\. Waiting for /advisor confirm\.")
        check(m.group(1) == backup, f"rollback picks the apply backup {backup}")
        m = server.ask("advisor confirm", r"Rollback of (\S+) done: (\d+) files restored byte for byte")
        check(int(m.group(2)) == len(changed), f"rollback restored {len(changed)} files")
        restored = hashes(folder)
        same = [f for f in changed if restored[f] == before[f]]
        check(len(same) == len(changed),
              f"rollback: {', '.join(changed)} are byte for byte what they were before apply")
        others = [f for f in old if f not in changed]
        check(all(restored[f] == before[f] for f in others), f"the other {len(others)} config files were never touched")
        summary["rollback"] = {"backup": backup, "files": int(m.group(2)), "identical": len(same)}
        server.stop()
        all_lines += server.lines

        server = start(folder, args.image, "third start (rolled back)")
        new_errors = normalized_errors(server.lines) - baseline_errors
        check(not new_errors, "the server started after the rollback with no new errors" +
              ("" if not new_errors else ": " + "; ".join(sorted(new_errors))))
        third, _ = scan(server, folder, "third scan")
        save(out, "scan-3.json", json.dumps(third, indent=2) + "\n", folder)
        check("simulation-distance" in findings(third), "after the rollback simulation-distance is reported again")
        server.stop()
        all_lines += server.lines
        summary["steps"] = ["scan", "apply", "restart", "rollback", "restart"]
        return summary
    finally:
        if server is not None and server.proc.poll() is None:
            subprocess.run(["docker", "rm", "-f", CONTAINER], stdout=subprocess.DEVNULL)
            all_lines += server.lines
        save(out, "console.log", "\n".join(all_lines) + "\n", folder)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("server_dir")
    ap.add_argument("out_dir")
    ap.add_argument("--image", required=True)
    ap.add_argument("--software", required=True)
    ap.add_argument("--java", type=int, required=True)
    ap.add_argument("--plugins", action="store_true")
    ap.add_argument("--scan-only", action="store_true")
    ap.add_argument("--folia", action="store_true")
    args = ap.parse_args(argv)
    try:
        summary = run(args)
        summary["result"] = "passed"
        code = 0
    except AssertionError as exc:
        print(f"FAILED: {exc}", flush=True)
        summary = {"result": "failed", "error": str(exc)}
        code = 1
    with open(os.path.join(args.out_dir, "summary.json"), "w", encoding="utf-8") as fh:
        fh.write(scrub(json.dumps(summary, indent=2) + "\n", args.server_dir))
    return code


if __name__ == "__main__":
    sys.exit(main())
