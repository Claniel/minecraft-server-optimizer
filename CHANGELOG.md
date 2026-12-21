# Changelog

## 1.0.0 (2026-12-21)

First release.

- `/advisor scan`: software and version, Java, JVM flags, heap against the machine or container memory, garbage collector, `server.properties`, `bukkit.yml`, `spigot.yml`, `paper-global.yml`, `paper-world-defaults.yml` with per world overrides, `purpur.yml`, installed plugins against 21 plugin profiles, worlds (loaded chunks, entities by type, block entities, hoppers, the most crowded chunks, size on disk) and MSPT and TPS from spark or Paper.
- Findings in three groups (critical, recommended, optional), each with what is wrong, why, the measured effect or "not measured yet", the gameplay impact and the exact change.
- Reports in chat (clickable pages), Markdown and JSON, and a chest GUI on Paper.
- Start script lines for the detected memory: Aikar's flags, Java defaults and ZGC.
- `/advisor apply <id ...|all-recommended>` with a diff preview, `/advisor confirm` within 60 seconds, a backup first and comment keeping edits.
- `/advisor rollback [backup]` restores the exact bytes.
- `/advisor update-data` (off by default) fetches newer guide data over HTTPS and keeps the bundled copy on any failure.
- Paper and Purpur 1.21.11 and 26.3, Folia 26.3 (server.properties, JVM, memory and plugins; no world stats), Spigot 1.21.11 (scan only), tested in CI on real servers.
