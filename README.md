# Minecraft Server Optimizer: a lag fix plugin for Paper, Purpur and Spigot

**Find out what makes your Minecraft server lag and fix it safely.** ServerOptimizer is a plugin that scans the whole server (software, Java, JVM flags, memory, every config file, your plugins and your worlds), compares it with tested advice and tells you what to change, why, and what players will notice. With one command and a confirmation it applies the safe changes for you, with a backup and a one command rollback.

[![CI](https://github.com/Claniel/minecraft-server-optimizer/actions/workflows/ci.yml/badge.svg)](https://github.com/Claniel/minecraft-server-optimizer/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/Claniel/minecraft-server-optimizer)](https://github.com/Claniel/minecraft-server-optimizer/releases/latest)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

```text
/advisor scan
/advisor apply all-recommended
/advisor confirm
```

![The /advisor scan summary from a real CI run on Paper](docs/demo.svg)

## A real scan

This comes from a CI run of the plugin: Paper 26.3 in a container with 2 CPUs and 3 GB of memory, started with `-Xms1G -Xmx2560M`, with five real plugins from Modrinth (LuckPerms, CoreProtect, WorldEdit, WorldGuard and Chunky) and a fresh world where the test built a floor of 128 hoppers and 260 armor stands in one chunk. `/advisor scan` found **1 critical, 20 recommended and 18 optional** findings, among them:

| Severity | Finding | Gameplay impact |
|---|---|---|
| critical | `jvm-heap-over-limit`: a 2.5 GB heap plus about 800 MB the JVM needs outside it does not fit in the 3 GB container. Suggests `-Xmx1792M`. | none |
| recommended | `world-crowded-1`: 260 entities in chunk 0, 0, all armor stands, with a teleport command | medium |
| recommended | `world-hoppers-1`: 128 hoppers in one chunk | medium |
| recommended | `armor-stands-tick`: true to false, because 260 armor stands are loaded | low |
| recommended | `optimize-explosions`, `despawn-ranges-monster`, `entity-per-chunk-save-limit`, `grass-spread` and 2 more Paper settings | none or low |
| recommended | `simulation-distance`: 10 to 6 for a survival server with 30 players, `redstone-implementation`, `tick-inactive-villagers` | medium |
| recommended | CoreProtect `hopper-transactions`, WorldGuard `ignore-hopper-item-move-events`, Chunky `update-interval` and 4 more plugin settings (advice only) | none or low |
| optional | `view-distance` 10 to 8, entity activation and tracking ranges, spawn limits, G1 tuning, compact object headers | none to medium |

Then `/advisor apply all-recommended simulation-distance` showed a 14 line diff and `/advisor confirm` wrote it: exactly 14 lines changed in `paper-world-defaults.yml` and `server.properties`, every comment kept. After a restart the server had no new errors, those findings were gone and the world ran with simulation distance 6. `/advisor rollback` put both files back byte for byte.

Read the whole report [on the site](https://claniel.github.io/minecraft-server-optimizer/report.html), as [Markdown](docs/sample/report.md) or [JSON](docs/sample/report.json), or see the [apply preview](docs/sample/apply-preview.diff).

## Install

Paper, Purpur or Folia 1.21.11 or 26.3, or Spigot 1.21.11 (scan only). Java 21 or newer. Put the jar in `plugins/` and restart:

```bash
curl -fLo plugins/ServerOptimizer.jar https://github.com/Claniel/minecraft-server-optimizer/releases/latest/download/ServerOptimizer.jar
```

Then, as an operator or in the console:

```text
/advisor scan
```

The scan changes nothing. It prints a summary in chat with clickable pages and writes the full report to `plugins/ServerOptimizer/reports/latest.md` and `latest.json`.

## What the scan checks

| Area | What it reads |
|---|---|
| Server software | Paper, Purpur, Folia, Spigot and forks, the Minecraft version and whether it is a tested one |
| Java | Version, vendor, whether it is a long term release |
| JVM flags | The real start command (from the running JVM), heap size, `-Xms`, the garbage collector, Aikar's flags |
| Memory | The heap against the machine or the **container memory limit** (Docker, Pterodactyl and other panels), CPUs |
| Configs | `server.properties`, `bukkit.yml`, `spigot.yml`, `paper-global.yml`, `paper-world-defaults.yml`, the per world `paper-world.yml` files and world overrides in `spigot.yml` and `purpur.yml` |
| Plugins | Every plugin against 21 profiles of popular plugins (CoreProtect, WorldGuard, Chunky, dynmap, BlueMap, mcMMO, Citizens, Geyser and more), with their lag sources and config advice |
| Worlds | Loaded chunks, entities by type, block entities, hoppers, the most crowded chunks with coordinates, dropped items, folder size |
| Performance | TPS and MSPT from spark (Paper bundles it) or from the Paper API |

Each finding says:

- **what** is wrong on your server, with the current value,
- **why** it matters,
- the **measured effect** from the guide's benchmarks, or "not measured yet" when there is no benchmark for it,
- the **gameplay impact**: none, low, medium or high, and what players would notice,
- the **exact change**: file, key, old and new value.

Findings come in three groups: **critical** (fix now), **recommended** and **optional**.

## Commands

All commands are for operators by default. Aliases: `/optimizer`, `/serveroptimizer`.

| Command | What it does |
|---|---|
| `/advisor scan` | Scan the server and write the reports. Changes nothing. |
| `/advisor page <n>` | The next page of findings in chat. |
| `/advisor show <id>` | One finding in full: what, why, effect, impact, change. |
| `/advisor jvm` | Start script lines for your memory: Aikar's flags, Java defaults and ZGC. |
| `/advisor gui` | The findings in a chest menu (not on Spigot). |
| `/advisor apply <id ...>` | Preview the change of one or more findings as a diff. |
| `/advisor apply all-recommended` | Preview the safe set: recommended findings with no or low gameplay impact. |
| `/advisor confirm` | Write the previewed change (within 60 seconds). Makes a backup first. |
| `/advisor cancel` | Drop the preview. |
| `/advisor rollback [backup]` | Preview putting the files back from a backup (the newest by default), then `/advisor confirm`. |
| `/advisor backups` | List the backups. |
| `/advisor update-data` | Download newer guide data (off until you turn it on in `config.yml`). |
| `/advisor reload` | Reload `config.yml` and the guide data. |

### Permissions

| Permission | Allows |
|---|---|
| `serveroptimizer.scan` | scan, page, show, jvm, gui |
| `serveroptimizer.apply` | apply, confirm, cancel |
| `serveroptimizer.rollback` | rollback, backups |
| `serveroptimizer.update` | update-data |
| `serveroptimizer.reload` | reload |
| `serveroptimizer.*` | all of the above |

All of them default to operators only.

## How apply keeps your server safe

- **Preview first.** `/advisor apply` shows a unified diff and writes it to `plugins/ServerOptimizer/pending/`. Nothing is written until you type `/advisor confirm` within 60 seconds. Each person confirms only their own preview.
- **Backup first.** Every write makes a timestamped backup in `plugins/ServerOptimizer/backups/` with SHA-256 hashes. `/advisor rollback` restores the exact bytes and keeps a backup of what it replaced.
- **Comments and formatting stay.** Only the value on the changed line is replaced: comments, blank lines, quotes, key order, indentation, Windows line endings and the byte order mark are kept. Each edit is checked by parsing the file before and after: only the planned keys may differ.
- **Only the server's own config files**, only keys that already exist, only plain values. The plugin never edits plugin configs (plugins rewrite them on shutdown), never edits your start script, never deletes worlds, chunks, entities or blocks.
- **Gameplay stays the same unless you ask.** `all-recommended` only takes changes with no or low gameplay impact. Settings players may notice (view distance, simulation distance, redstone, mob AI) change only when you name them by id. Add ids to `apply.never-change` to lock them completely.
- **Atomic writes.** Files are written to a temporary file and moved into place, so a crash never leaves half a config.
- **Restart to use the new values.** The plugin says which changes need a restart (all of them, for server config files).

Check the effect under load with the same stress test before and after the change, for example with [ServerStressTest](https://github.com/Claniel/minecraft-server-stress-test).

## Start script and Aikar's flags

`/advisor jvm` prints start script lines sized for the memory it detects, from the guide's calculator: it leaves room for the JVM's own memory and, in a container, for the limit set by your host. You get three variants, Aikar's flags (G1, tuned for Minecraft), plain Java defaults and ZGC, as one line, a `start.sh` and a `start.bat`. The plugin never changes the start script for you.

## What works where

| | Scan | Apply and rollback | World stats | TPS and MSPT |
|---|---|---|---|---|
| Paper 1.21.11, 26.3 | yes | yes | yes | spark or Paper |
| Purpur 1.21.11, 26.3 | yes, plus `purpur.yml` | yes | yes | spark or Paper |
| Folia 26.3 | `server.properties`, JVM, memory, plugins (the guide has no Folia values for the Paper config files yet) | yes, for `server.properties` | skipped (regions tick on their own threads) | with spark |
| Spigot 1.21.11 | yes, the Paper settings are left out | no, copy the changes from the report | yes | with spark |
| Paper 26.4.1 (alpha) | tested in CI as experimental | | | |
| Forks (Leaf, Pufferfish and others) | should work as Paper, not tested in CI | | | |

Every version in the table except the forks is tested on a real server in CI on each change. Paper, Purpur and Folia: scan, apply, restart, rollback, restart. Spigot: scan, and apply must refuse.

## The advice and where it comes from

The plugin bundles the data from the [Minecraft server optimization guide](https://github.com/Claniel/minecraft-server-optimization): 49 settings with their defaults, recommended values or ranges, values per playstyle and player count, gameplay impact, sources and benchmark results, plus 21 plugin profiles. The data is versioned and checked against its JSON schema, and the plugin works fully offline.

Turn on `data-updates.enabled` in `config.yml` and run `/advisor update-data` to fetch newer data. It only uses HTTPS, checks the schema version and every field, and keeps the bundled data if anything is wrong.

Pick your playstyle (`survival`, `smp`, `minigames` or `farms`) and the player count in `config.yml`, so values like the simulation distance match your server.

## FAQ

**Will it change my server without asking?**
No. The scan only reads. Apply shows a diff and waits for `/advisor confirm`, and every write has a backup.

**Does it delete entities, items or chunks to fix lag?**
No. It shows where the crowded chunks are (with a teleport command) and leaves the decision to you.

**Can I undo a change?**
Yes: `/advisor rollback` puts the exact bytes back, then restart. Backups stay in `plugins/ServerOptimizer/backups/`.

**Does it work on a Pterodactyl panel or in Docker?**
Yes. It reads the container memory limit (cgroup v1 and v2), so the heap advice fits what your host gives you.

**Does it work with spark?**
Yes. It reads TPS and MSPT through the spark API (bundled with Paper), so the numbers in the report match `/spark tps`.

**Why is a setting "not measured yet"?**
The guide's benchmarks do not cover every setting yet. The plugin says so instead of guessing.

**Is it a replacement for a profiler?**
No. It fixes configuration and points at the usual lag sources. For a specific lag spike, use `/spark profiler`.

**Does it send data anywhere?**
No. The only network call is `/advisor update-data`, which is off by default and downloads the public guide data from GitHub.

## Related projects

- [Minecraft server optimization guide](https://github.com/Claniel/minecraft-server-optimization): the settings, the benchmarks and the reasons behind every recommendation in this plugin.
- [Minecraft Server Stress Test](https://github.com/Claniel/minecraft-server-stress-test): fake players that walk, mine, build and fight while it measures the lag, to check a change under load.
- [Minecraft server Agent Skills](https://github.com/Claniel/minecraft-server-agent-skills): skills for AI coding agents to set up Paper, fix lag and read crash logs.

## Contributing

Bug reports, scan results, new plugin profiles and pull requests are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md). To change a recommended value, open an issue in the [guide](https://github.com/Claniel/minecraft-server-optimization), where the data lives.

## License

[MIT](LICENSE)
