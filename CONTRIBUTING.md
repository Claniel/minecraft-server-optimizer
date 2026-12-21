# Contributing

Thanks for helping! Bug reports, scan results from your server, new plugin profiles and pull requests are all welcome.

## Reporting a bug

Open an issue with:

- the server software and version (`/version`),
- the command you ran,
- the part of `plugins/ServerOptimizer/reports/latest.md` that matters,
- any errors from the console.

The report has no IP addresses or host names, but look through it before you paste it anyway.

## Changing the advice

The values, ranges, sources and benchmark results come from the [Minecraft server optimization guide](https://github.com/Claniel/minecraft-server-optimization) (`data/recommendations.json` and `data/plugin-profiles.json`). Suggest changes to a value there, so the guide, the plugin and everyone else using the data stay in step. This repository bundles a copy in `data/`.

## Making a change

1. Fork the repository and create a branch.
2. Build and run the unit tests: `./gradlew build` (Java 21 or newer).
3. Open a pull request. CI builds the plugin and runs scan, apply, restart and rollback on real Paper, Purpur, Folia and Spigot servers.

### Where things are

| Folder | What is there |
|---|---|
| `src/main/java/.../scan/` | Reading the server: layout, configs, JVM, memory limits |
| `src/main/java/.../analyze/` | Comparing it with the guide data, JVM advice and start script lines |
| `src/main/java/.../edit/` | The comment keeping YAML and properties editor, backups, apply and rollback |
| `src/main/java/.../report/` | Chat, Markdown and JSON reports |
| `src/main/java/.../platform/` | Paper, Folia and Spigot differences, live world stats, spark |
| `data/` | The bundled guide data and its JSON schemas |
| `src/test/resources/fixtures/` | Made-up server configs for the unit tests |
| `tests/integration/` | The real server test that CI runs |

### Rules for the plugin

These are part of what the plugin promises, so pull requests must keep them:

- `/advisor scan` never changes anything.
- Nothing is written without a preview and `/advisor confirm`.
- Every write makes a timestamped backup first, and rollback restores the exact bytes.
- Only existing keys in the server's own config files are changed. Comments, quotes, order and line endings stay.
- Settings with a medium or high gameplay impact are never part of `all-recommended`. They change only when named by id.
- The plugin never deletes worlds, chunks, entities or blocks, never edits plugin configs and never edits the start script.
- Reports have paths relative to the server folder and no host names, IP addresses or secrets.

## Style

Plain, friendly English in code comments, messages and docs. No long dashes.
