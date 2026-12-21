# Server scan report

Made by ServerOptimizer 1.0.0 on 2026-12-21T21:51:35Z with the guide data (bundled snapshot, plugin profiles 2026-12-21, benchmarks not run yet).

**1 critical, 20 recommended, 18 optional.** `/advisor apply all-recommended` would change 7: `armor-stands-tick`, `despawn-ranges-monster`, `entity-per-chunk-save-limit`, `grass-spread`, `optimize-explosions`, `treasure-maps-villager-trade`, `update-pathfinding-on-block-update`.

## Server

| | |
|---|---|
| Software | Paper 26.3 (26.3-277-1f0289c (MC: 26.3)) |
| Java | 25.0.5.1 (Eclipse Adoptium), OpenJDK 64-Bit Server VM, Linux amd64 |
| Heap | max 2.5 GB (-Xmx 2.5 GB), -Xms 1 GB |
| Memory | 3 GB (container limit) |
| Garbage collector | G1, Java defaults |
| CPUs available | 2 |
| JVM flags | `-Xms1G -Xmx2560M` |
| Tick times | 19.5 TPS (1 min), 49.1 ms per tick, 540.5 ms at the 95th percentile (from spark) |
| Profile | survival, 30 players (max-players in server.properties) |

## Findings

### Critical (1)

#### `jvm-heap-over-limit` The heap does not fit in the memory limit

- **What:** The heap may grow to 2.5 GB and the JVM needs about 800 MB (an estimate until the benchmark measures it) outside the heap, but the container has 3 GB.
- **Why:** When the container runs out of memory it is killed without an error in the server log.
- **Measured effect:** not measured
- **Gameplay impact:** none. Players will not notice.
- **Change:** Lower -Xmx to 1792M. Keep the container or panel limit at 3 GB or more.
- **Apply:** by hand. The start script is printed, never edited.

Sources: <https://claniel.github.io/minecraft-server-optimization/java/#heap-vs-container>

### Recommended (20)

#### `perf-close-to-limit` Close to the 50 ms tick limit

- **What:** The server needs 49.1 ms per tick on average (from spark).
- **Why:** A tick has 50 ms. Above that the server falls below 20 TPS and players see lag.
- **Measured effect:** measured now
- **Gameplay impact:** none. Lag is what players notice.
- **Change:** Look at the worst chunks and the critical and recommended findings first. Then run /spark profiler start, wait a few minutes, and /spark profiler stop for the exact cause.
- **Apply:** by hand. This is a diagnosis, not a setting.

#### `world-crowded-1` 260 entities in one chunk of world

- **What:** Chunk 0, 0 in world has 260 entities, most of them armor_stand (260). Block coordinates 0 to 15, 0 to 15.
- **Why:** Entities are the most common cause of lag: each one ticks, looks for paths, collides and is sent to players.
- **Measured effect:** not measured
- **Gameplay impact:** medium. Removing animals or mobs changes what players built; talk to them first.
- **Change:** Look at what is there (/tp @s 8 ~ 8) and shrink the farm or pen, or cap it with the spawn limits and collision settings in this report.
- **Apply:** by hand. The plugin never removes entities.

Sources: <https://claniel.github.io/minecraft-server-optimization/checklists/>

#### `world-hoppers-1` 128 hoppers in one chunk of world

- **What:** Chunk 0, 0 in world has 128 hoppers. Block coordinates 0 to 15, 0 to 15.
- **Why:** Hoppers check for items every tick. Hundreds in one place add up, more so with protection or logging plugins that watch them.
- **Measured effect:** not measured
- **Gameplay impact:** medium. Rebuilding a sorting system is the players' call.
- **Change:** Look at the build (/tp @s 8 ~ 8), and see the hopper settings and plugin advice in this report.
- **Apply:** by hand. The plugin never changes blocks.

Sources: <https://claniel.github.io/minecraft-server-optimization/config/paper-world-defaults-yml/>

#### `armor-stands-tick` armor-stands-tick: true to false

- **What:** entities.armor-stands.tick is true in config/paper-world-defaults.yml. 260 armor stands are loaded right now.
- **Why:** Whether armor stands tick. Decorative stands do not need to; contraptions that push stands with pistons or water do. Guide advice: false if you have many decorative armor stands.
- **Measured effect:** not measured yet (no benchmark covers this setting)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** In config/paper-world-defaults.yml set entities.armor-stands.tick to false.
- **Apply:** `/advisor apply armor-stands-tick` (part of all-recommended), then restart the server.

```yaml
# config/paper-world-defaults.yml
entities.armor-stands.tick: true  ->  false
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/paper-world-defaults-yml/>, <https://docs.papermc.io/paper/reference/world-configuration/>

#### `despawn-ranges-monster` despawn-ranges-monster: set to soft 28, hard 96

- **What:** entities.spawning.despawn-ranges.monster is hard default, soft default in config/paper-world-defaults.yml.
- **Why:** Monsters farther than the hard range from every player despawn at once; between soft and hard they despawn at random. default means the vanilla 128 and 32. Guide advice: soft 28, hard 96.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** In config/paper-world-defaults.yml set entities.spawning.despawn-ranges.monster.soft to 28, entities.spawning.despawn-ranges.monster.hard to 96.
- **Apply:** `/advisor apply despawn-ranges-monster` (part of all-recommended), then restart the server.

```yaml
# config/paper-world-defaults.yml
entities.spawning.despawn-ranges.monster.soft: default  ->  28
entities.spawning.despawn-ranges.monster.hard: default  ->  96
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/paper-world-defaults-yml/>, <https://docs.papermc.io/paper/reference/world-configuration/>, <https://minecraft.wiki/w/Mob_spawning>

#### `entity-per-chunk-save-limit` entity-per-chunk-save-limit: set to arrow 16, ender_pearl 8, experience_orb 16, fireball 8, small_fireball 8, snowball 8

- **What:** chunks.entity-per-chunk-save-limit is arrow -1, ender_pearl -1, experience_orb -1, fireball -1, small_fireball -1, snowball -1 in config/paper-world-defaults.yml.
- **Why:** Caps how many entities of a type a chunk saves. Prevents chunks that hold thousands of arrows or orbs and lag every time they load. Guide advice: arrow 16, experience_orb 16, the others 8.
- **Measured effect:** not measured yet (no benchmark covers this setting)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** In config/paper-world-defaults.yml set chunks.entity-per-chunk-save-limit.arrow to 16, chunks.entity-per-chunk-save-limit.ender_pearl to 8, chunks.entity-per-chunk-save-limit.experience_orb to 16, chunks.entity-per-chunk-save-limit.fireball to 8, chunks.entity-per-chunk-save-limit.small_fireball to 8, chunks.entity-per-chunk-save-limit.snowball to 8.
- **Apply:** `/advisor apply entity-per-chunk-save-limit` (part of all-recommended), then restart the server.

```yaml
# config/paper-world-defaults.yml
chunks.entity-per-chunk-save-limit.arrow: -1  ->  16
chunks.entity-per-chunk-save-limit.ender_pearl: -1  ->  8
chunks.entity-per-chunk-save-limit.experience_orb: -1  ->  16
chunks.entity-per-chunk-save-limit.fireball: -1  ->  8
chunks.entity-per-chunk-save-limit.small_fireball: -1  ->  8
chunks.entity-per-chunk-save-limit.snowball: -1  ->  8
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/paper-world-defaults-yml/>, <https://docs.papermc.io/paper/reference/world-configuration/>

#### `grass-spread` grass-spread: 1 to 4

- **What:** tick-rates.grass-spread is 1 in config/paper-world-defaults.yml.
- **Why:** Ticks between grass and mycelium spread checks. Grass spreads a little slower with higher values. Guide advice: 2 to 4.
- **Measured effect:** not measured yet (no benchmark covers this setting)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** In config/paper-world-defaults.yml set tick-rates.grass-spread to 4.
- **Apply:** `/advisor apply grass-spread` (part of all-recommended), then restart the server.

```yaml
# config/paper-world-defaults.yml
tick-rates.grass-spread: 1  ->  4
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/paper-world-defaults-yml/>, <https://docs.papermc.io/paper/reference/world-configuration/>

#### `optimize-explosions` optimize-explosions: false to true

- **What:** environment.optimize-explosions is false in config/paper-world-defaults.yml.
- **Why:** Caches entity lookups during an explosion instead of recalculating them throughout. Helps TNT cannons, creeper farms and wither fights. Guide advice: true.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** none. Players will not notice.
- **Change:** In config/paper-world-defaults.yml set environment.optimize-explosions to true.
- **Apply:** `/advisor apply optimize-explosions` (part of all-recommended), then restart the server.

```yaml
# config/paper-world-defaults.yml
environment.optimize-explosions: false  ->  true
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/paper-world-defaults-yml/>, <https://docs.papermc.io/paper/reference/world-configuration/>

#### `redstone-implementation` redstone-implementation: VANILLA to ALTERNATE_CURRENT

- **What:** misc.redstone-implementation is VANILLA in config/paper-world-defaults.yml. For a survival server with up to 30 players the guide suggests ALTERNATE_CURRENT.
- **Why:** Algorithm for redstone dust power updates. The alternatives are much cheaper on big dust lines but update blocks in a different order, which can break timing sensitive builds. Guide advice: ALTERNATE_CURRENT, after testing your contraptions.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** medium. Players may notice. Test it on your server first.
- **Change:** In config/paper-world-defaults.yml set misc.redstone-implementation to ALTERNATE_CURRENT.
- **Apply:** `/advisor apply redstone-implementation` (only when listed by id), then restart the server.

```yaml
# config/paper-world-defaults.yml
misc.redstone-implementation: VANILLA  ->  ALTERNATE_CURRENT
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/paper-world-defaults-yml/>, <https://docs.papermc.io/paper/reference/world-configuration/>

#### `simulation-distance` simulation-distance: 10 to 6

- **What:** simulation-distance is 10 in server.properties. The guide's range is 4.0 to 8.0, so this is outside it. For a survival server with up to 30 players the guide suggests 6.
- **Why:** Radius in chunks where entities, crops, redstone and random ticks run. Farms outside it stop working while no player is near. Guide advice: 5 to 6.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** medium. Players may notice. Test it on your server first.
- **Change:** In server.properties set simulation-distance to 6.
- **Apply:** `/advisor apply simulation-distance` (only when listed by id), then restart the server.

```yaml
# server.properties
simulation-distance: 10  ->  6
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/server-properties/>, <https://minecraft.wiki/w/Simulation_distance>, <https://docs.papermc.io/paper/reference/server-properties/>

#### `tick-inactive-villagers` tick-inactive-villagers: true to false

- **What:** world-settings.default.entity-activation-range.tick-inactive-villagers is true in spigot.yml. For a survival server with up to 30 players the guide suggests false.
- **Why:** Whether villagers outside the activation range keep ticking normally. True keeps iron farms and breeders working when players are far. Guide advice: false, unless players rely on far away villager farms.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** medium. Players may notice. Test it on your server first.
- **Change:** In spigot.yml set world-settings.default.entity-activation-range.tick-inactive-villagers to false.
- **Apply:** `/advisor apply tick-inactive-villagers` (only when listed by id), then restart the server.

```yaml
# spigot.yml
world-settings.default.entity-activation-range.tick-inactive-villagers: true  ->  false
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/spigot-yml/>, <https://docs.papermc.io/paper/reference/spigot-configuration/>

#### `treasure-maps-villager-trade` treasure-maps-villager-trade: false to true

- **What:** environment.treasure-maps.find-already-discovered.villager-trade is false in config/paper-world-defaults.yml.
- **Why:** When false, a cartographer trade searches the world for a structure nobody has found yet, which can load and generate many chunks on old worlds. Guide advice: true (and loot-tables: true).
- **Measured effect:** not measured yet (no benchmark covers this setting)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** In config/paper-world-defaults.yml set environment.treasure-maps.find-already-discovered.villager-trade to true.
- **Apply:** `/advisor apply treasure-maps-villager-trade` (part of all-recommended), then restart the server.

```yaml
# config/paper-world-defaults.yml
environment.treasure-maps.find-already-discovered.villager-trade: false  ->  true
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/paper-world-defaults-yml/>, <https://docs.papermc.io/paper/reference/world-configuration/>

#### `update-pathfinding-on-block-update` update-pathfinding-on-block-update: true to false

- **What:** misc.update-pathfinding-on-block-update is true in config/paper-world-defaults.yml.
- **Why:** Recalculates mob paths when a nearby block changes. The PaperMC docs say turning it off can improve performance significantly with almost no noticeable effect on game mechanics. Guide advice: false; the PaperMC docs say the gameplay effect is barely noticeable.
- **Measured effect:** not measured yet (no benchmark covers this setting)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** In config/paper-world-defaults.yml set misc.update-pathfinding-on-block-update to false.
- **Apply:** `/advisor apply update-pathfinding-on-block-update` (part of all-recommended), then restart the server.

```yaml
# config/paper-world-defaults.yml
misc.update-pathfinding-on-block-update: true  ->  false
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/paper-world-defaults-yml/>, <https://docs.papermc.io/paper/reference/world-configuration/>

#### `plugin-chunky-continue-on-restart` Chunky: continue-on-restart false to true

- **What:** continue-on-restart is false in plugins/Chunky/config.yml.
- **Why:** Resumes saved tasks after a restart, handy for long runs split over several nights.
- **Measured effect:** not measured (plugin settings are not benchmarked)
- **Gameplay impact:** none. Players will not notice.
- **Change:** Stop the server, set continue-on-restart to true in plugins/Chunky/config.yml, and start it again.
- **Apply:** by hand. Plugin configs are not edited automatically: many plugins save their config on shutdown and would undo it.

Sources: <https://raw.githubusercontent.com/pop4959/Chunky/master/bukkit/src/main/resources/config.yml>

#### `plugin-chunky-update-interval` Chunky: update-interval 1 to 10

- **What:** update-interval is 1 in plugins/Chunky/config.yml.
- **Why:** Prints progress every 10 seconds instead of every second, keeping the console readable.
- **Measured effect:** not measured (plugin settings are not benchmarked)
- **Gameplay impact:** none. Players will not notice.
- **Change:** Stop the server, set update-interval to 10 in plugins/Chunky/config.yml, and start it again.
- **Apply:** by hand. Plugin configs are not edited automatically: many plugins save their config on shutdown and would undo it.

Sources: <https://raw.githubusercontent.com/pop4959/Chunky/master/bukkit/src/main/resources/config.yml>

#### `plugin-coreprotect-hopper-transactions` CoreProtect: hopper-transactions true to false

- **What:** hopper-transactions is true in plugins/CoreProtect/config.yml.
- **Why:** Stops logging every hopper transfer, usually the largest source of rows on farm-heavy servers.
- **Measured effect:** not measured (plugin settings are not benchmarked)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** Stop the server, set hopper-transactions to false in plugins/CoreProtect/config.yml, and start it again.
- **Apply:** by hand. Plugin configs are not edited automatically: many plugins save their config on shutdown and would undo it.

Sources: <https://raw.githubusercontent.com/PlayPro/CoreProtect/master/src/main/java/net/coreprotect/config/Config.java>

#### `plugin-coreprotect-leaf-decay` CoreProtect: leaf-decay true to false

- **What:** leaf-decay is true in plugins/CoreProtect/config.yml.
- **Why:** Natural leaf decay creates many rows that are rarely needed for grief rollback.
- **Measured effect:** not measured (plugin settings are not benchmarked)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** Stop the server, set leaf-decay to false in plugins/CoreProtect/config.yml, and start it again.
- **Apply:** by hand. Plugin configs are not edited automatically: many plugins save their config on shutdown and would undo it.

Sources: <https://raw.githubusercontent.com/PlayPro/CoreProtect/master/src/main/java/net/coreprotect/config/Config.java>

#### `plugin-coreprotect-water-flow` CoreProtect: water-flow true to false

- **What:** water-flow is true in plugins/CoreProtect/config.yml.
- **Why:** Stops logging water spread; you lose clean rollback of things water washed away.
- **Measured effect:** not measured (plugin settings are not benchmarked)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** Stop the server, set water-flow to false in plugins/CoreProtect/config.yml, and start it again.
- **Apply:** by hand. Plugin configs are not edited automatically: many plugins save their config on shutdown and would undo it.

Sources: <https://raw.githubusercontent.com/PlayPro/CoreProtect/master/src/main/java/net/coreprotect/config/Config.java>

#### `plugin-worldguard-event-handling-ignore-hopper-item-move-events` WorldGuard: event-handling.ignore-hopper-item-move-events false to true

- **What:** event-handling.ignore-hopper-item-move-events is false in plugins/WorldGuard/config.yml.
- **Why:** Skips protection checks on hopper transfers for a small gain on hopper-heavy servers; the trade-off is that hoppers right next to a region border can pull items out of it.
- **Measured effect:** not measured (plugin settings are not benchmarked)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** Stop the server, set event-handling.ignore-hopper-item-move-events to true in plugins/WorldGuard/config.yml, and start it again.
- **Apply:** by hand. Plugin configs are not edited automatically: many plugins save their config on shutdown and would undo it.

Sources: <https://worldguard.enginehub.org/en/latest/config/>

#### `plugin-worldguard-summary-on-start` WorldGuard: summary-on-start true to false

- **What:** summary-on-start is true in plugins/WorldGuard/config.yml.
- **Why:** Only removes a noisy per-world summary at startup; the docs suggest disabling it when you have many worlds.
- **Measured effect:** not measured (plugin settings are not benchmarked)
- **Gameplay impact:** none. Players will not notice.
- **Change:** Stop the server, set summary-on-start to false in plugins/WorldGuard/config.yml, and start it again.
- **Apply:** by hand. Plugin configs are not edited automatically: many plugins save their config on shutdown and would undo it.

Sources: <https://worldguard.enginehub.org/en/latest/config/>

### Optional (18)

#### `jvm-compact-headers` Compact object headers are off

- **What:** Java 25 can shrink every object header to 8 bytes with -XX:+UseCompactObjectHeaders.
- **Why:** Minecraft makes many small objects, so the heap holds the same data in less space. Paper's flags for 26.x include it.
- **Measured effect:** not measured yet (the guide's JVM benchmark will fill this in)
- **Gameplay impact:** none. Players will not notice.
- **Change:** Add -XX:+UseCompactObjectHeaders.
- **Apply:** by hand. The start script is printed, never edited.

Sources: <https://claniel.github.io/minecraft-server-optimization/java/>

#### `jvm-g1-untuned` G1 with Java's default settings

- **What:** The server runs G1 without the G1 tuning Paper recommends (Aikar's flags).
- **Why:** Aikar's flags give G1 a larger young generation for Minecraft's many short lived objects. PaperMC also says plain defaults are fine on a modern JVM; the guide benchmarks both.
- **Measured effect:** not measured yet (the guide's JVM benchmark will fill this in)
- **Gameplay impact:** none. Players will not notice.
- **Change:** If you want to try them, use the Aikar's flags line below.
- **Apply:** by hand. The start script is printed, never edited.

Sources: <https://claniel.github.io/minecraft-server-optimization/java/>

#### `activation-range-animals` activation-range-animals: 32 to 16

- **What:** world-settings.default.entity-activation-range.animals is 32 in spigot.yml. The guide's range is 16.0 to 32.0, so this is inside it. For a survival server with up to 30 players the guide suggests 16.
- **Why:** Animals farther than this many blocks from any player only tick now and then. Breeding and growing slow down outside the range. Guide advice: 16 to 24.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** medium. Players may notice. Test it on your server first.
- **Change:** In spigot.yml set world-settings.default.entity-activation-range.animals to 16.
- **Apply:** `/advisor apply activation-range-animals` (only when listed by id), then restart the server.

```yaml
# spigot.yml
world-settings.default.entity-activation-range.animals: 32  ->  16
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/spigot-yml/>, <https://docs.papermc.io/paper/reference/spigot-configuration/>

#### `activation-range-misc` activation-range-misc: 16 to 12

- **What:** world-settings.default.entity-activation-range.misc is 16 in spigot.yml. The guide's range is 8.0 to 16.0, so this is inside it.
- **Why:** Activation range for miscellaneous entities. Guide advice: 8 to 12.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** In spigot.yml set world-settings.default.entity-activation-range.misc to 12.
- **Apply:** `/advisor apply activation-range-misc` (only when listed by id), then restart the server.

```yaml
# spigot.yml
world-settings.default.entity-activation-range.misc: 16  ->  12
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/spigot-yml/>, <https://docs.papermc.io/paper/reference/spigot-configuration/>

#### `activation-range-monsters` activation-range-monsters: 32 to 24

- **What:** world-settings.default.entity-activation-range.monsters is 32 in spigot.yml. The guide's range is 16.0 to 32.0, so this is inside it.
- **Why:** Same as above for hostile mobs. Mob farms that rely on mobs walking far from the player get slower. Guide advice: 24.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** medium. Players may notice. Test it on your server first.
- **Change:** In spigot.yml set world-settings.default.entity-activation-range.monsters to 24.
- **Apply:** `/advisor apply activation-range-monsters` (only when listed by id), then restart the server.

```yaml
# spigot.yml
world-settings.default.entity-activation-range.monsters: 32  ->  24
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/spigot-yml/>, <https://docs.papermc.io/paper/reference/spigot-configuration/>

#### `activation-range-villagers` activation-range-villagers: 32 to 16

- **What:** world-settings.default.entity-activation-range.villagers is 32 in spigot.yml. The guide's range is 16.0 to 32.0, so this is inside it.
- **Why:** Activation range for villagers, which have the most expensive AI in the game (job sites, beds, gossip, panic). Guide advice: 16 to 24.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** medium. Players may notice. Test it on your server first.
- **Change:** In spigot.yml set world-settings.default.entity-activation-range.villagers to 16.
- **Apply:** `/advisor apply activation-range-villagers` (only when listed by id), then restart the server.

```yaml
# spigot.yml
world-settings.default.entity-activation-range.villagers: 32  ->  16
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/spigot-yml/>, <https://docs.papermc.io/paper/reference/spigot-configuration/>

#### `merge-radius-exp` merge-radius-exp: -1.0 to 3.0

- **What:** world-settings.default.merge-radius.exp is -1.0 in spigot.yml. The guide's range is -1.0 to 6.0, so this is inside it.
- **Why:** Experience orbs within this many blocks combine when they spawn. 0 or less turns this merging off. Guide advice: 3.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** In spigot.yml set world-settings.default.merge-radius.exp to 3.0.
- **Apply:** `/advisor apply merge-radius-exp` (only when listed by id), then restart the server.

```yaml
# spigot.yml
world-settings.default.merge-radius.exp: -1.0  ->  3.0
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/spigot-yml/>, <https://docs.papermc.io/paper/reference/spigot-configuration/>

#### `merge-radius-item` merge-radius-item: 0.5 to 2.5

- **What:** world-settings.default.merge-radius.item is 0.5 in spigot.yml. The guide's range is 0.5 to 4.0, so this is inside it. For a survival server with up to 30 players the guide suggests 2.5.
- **Why:** Dropped items of the same kind within this many blocks merge into one stack entity. Fewer entities on the ground. Guide advice: 2.5.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** In spigot.yml set world-settings.default.merge-radius.item to 2.5.
- **Apply:** `/advisor apply merge-radius-item` (only when listed by id), then restart the server.

```yaml
# spigot.yml
world-settings.default.merge-radius.item: 0.5  ->  2.5
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/spigot-yml/>, <https://docs.papermc.io/paper/reference/spigot-configuration/>

#### `mob-spawn-range` mob-spawn-range: 8 to 6

- **What:** world-settings.default.mob-spawn-range is 8 in spigot.yml. The guide's range is 3.0 to 8.0, so this is inside it.
- **Why:** Radius in chunks around players where mobs may spawn. Keep it no larger than the simulation distance so mobs do not spawn where they cannot tick. Guide advice: at or below your simulation distance.
- **Measured effect:** not measured yet (no benchmark covers this setting)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** In spigot.yml set world-settings.default.mob-spawn-range to 6.
- **Apply:** `/advisor apply mob-spawn-range` (only when listed by id), then restart the server.

```yaml
# spigot.yml
world-settings.default.mob-spawn-range: 8  ->  6
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/spigot-yml/>, <https://docs.papermc.io/paper/reference/spigot-configuration/>

#### `spawn-limits-ambient` spawn-limits-ambient: 15 to 1

- **What:** spawn-limits.ambient is 15 in bukkit.yml. The guide's range is 1.0 to 15.0, so this is inside it.
- **Why:** Mob cap for bats. They have no gameplay use but still tick and fly around in caves. Guide advice: 1 to 5 (bats).
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** none. Players will not notice.
- **Change:** In bukkit.yml set spawn-limits.ambient to 1.
- **Apply:** `/advisor apply spawn-limits-ambient` (only when listed by id), then restart the server.

```yaml
# bukkit.yml
spawn-limits.ambient: 15  ->  1
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/bukkit-yml/>, <https://docs.papermc.io/paper/reference/bukkit-configuration/>, <https://minecraft.wiki/w/Mob_spawning>

#### `spawn-limits-animals` spawn-limits-animals: 10 to 8

- **What:** spawn-limits.animals is 10 in bukkit.yml. The guide's range is 5.0 to 10.0, so this is inside it.
- **Why:** Mob cap for passive animals that spawn naturally. Guide advice: 8.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** In bukkit.yml set spawn-limits.animals to 8.
- **Apply:** `/advisor apply spawn-limits-animals` (only when listed by id), then restart the server.

```yaml
# bukkit.yml
spawn-limits.animals: 10  ->  8
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/bukkit-yml/>, <https://docs.papermc.io/paper/reference/bukkit-configuration/>, <https://minecraft.wiki/w/Mob_spawning>

#### `spawn-limits-monsters` spawn-limits-monsters: 70 to 50

- **What:** spawn-limits.monsters is 70 in bukkit.yml. The guide's range is 30.0 to 70.0, so this is inside it. For a survival server with up to 30 players the guide suggests 50.
- **Why:** Mob cap for hostile mobs. Lower means fewer mobs to tick and path find, and fewer drops from mob farms. Guide advice: 50.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** medium. Players may notice. Test it on your server first.
- **Change:** In bukkit.yml set spawn-limits.monsters to 50.
- **Apply:** `/advisor apply spawn-limits-monsters` (only when listed by id), then restart the server.

```yaml
# bukkit.yml
spawn-limits.monsters: 70  ->  50
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/bukkit-yml/>, <https://docs.papermc.io/paper/reference/bukkit-configuration/>, <https://minecraft.wiki/w/Mob_spawning>

#### `spawn-limits-water-ambient` spawn-limits-water-ambient: 20 to 5

- **What:** spawn-limits.water-ambient is 20 in bukkit.yml. The guide's range is 3.0 to 20.0, so this is inside it.
- **Why:** Mob cap for fish. Oceans fill up with fish that nobody looks at. Guide advice: 3 to 5 (fish).
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** In bukkit.yml set spawn-limits.water-ambient to 5.
- **Apply:** `/advisor apply spawn-limits-water-ambient` (only when listed by id), then restart the server.

```yaml
# bukkit.yml
spawn-limits.water-ambient: 20  ->  5
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/bukkit-yml/>, <https://docs.papermc.io/paper/reference/bukkit-configuration/>, <https://minecraft.wiki/w/Mob_spawning>

#### `ticks-per-monster-spawns` ticks-per-monster-spawns: 1 to 5

- **What:** ticks-per.monster-spawns is 1 in bukkit.yml. The guide's range is 1.0 to 10.0, so this is inside it.
- **Why:** How often (in ticks) the server tries to spawn hostile mobs. Higher numbers mean fewer spawn attempts per second. Guide advice: 2 to 10.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** medium. Players may notice. Test it on your server first.
- **Change:** In bukkit.yml set ticks-per.monster-spawns to 5.
- **Apply:** `/advisor apply ticks-per-monster-spawns` (only when listed by id), then restart the server.

```yaml
# bukkit.yml
ticks-per.monster-spawns: 1  ->  5
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/bukkit-yml/>, <https://docs.papermc.io/paper/reference/bukkit-configuration/>

#### `tracking-range-animals` tracking-range-animals: 96 to 64

- **What:** world-settings.default.entity-tracking-range.animals is 96 in spigot.yml. The guide's range is 48.0 to 96.0, so this is inside it.
- **Why:** Distance at which animals are sent to players. Shorter ranges send fewer entity packets. Guide advice: 48 to 64.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** In spigot.yml set world-settings.default.entity-tracking-range.animals to 64.
- **Apply:** `/advisor apply tracking-range-animals` (only when listed by id), then restart the server.

```yaml
# spigot.yml
world-settings.default.entity-tracking-range.animals: 96  ->  64
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/spigot-yml/>, <https://docs.papermc.io/paper/reference/spigot-configuration/>

#### `tracking-range-monsters` tracking-range-monsters: 96 to 64

- **What:** world-settings.default.entity-tracking-range.monsters is 96 in spigot.yml. The guide's range is 48.0 to 96.0, so this is inside it.
- **Why:** Distance at which hostile mobs are sent to players. Guide advice: 48 to 64.
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** low. Players are unlikely to notice.
- **Change:** In spigot.yml set world-settings.default.entity-tracking-range.monsters to 64.
- **Apply:** `/advisor apply tracking-range-monsters` (only when listed by id), then restart the server.

```yaml
# spigot.yml
world-settings.default.entity-tracking-range.monsters: 96  ->  64
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/spigot-yml/>, <https://docs.papermc.io/paper/reference/spigot-configuration/>

#### `view-distance` view-distance: 10 to 8

- **What:** view-distance is 10 in server.properties. The guide's range is 6.0 to 10.0, so this is inside it. For a survival server with up to 30 players the guide suggests 8.
- **Why:** How many chunks around each player the server loads and sends. Cost grows with the square of the radius, mostly in chunk loading, generation and network. Guide advice: 8 (6 on small hosts).
- **Measured effect:** not measured yet (the guide's weekly benchmark will fill this in)
- **Gameplay impact:** medium. Players may notice. Test it on your server first.
- **Change:** In server.properties set view-distance to 8.
- **Apply:** `/advisor apply view-distance` (only when listed by id), then restart the server.

```yaml
# server.properties
view-distance: 10  ->  8
```

Sources: <https://claniel.github.io/minecraft-server-optimization/config/server-properties/>, <https://minecraft.wiki/w/Server.properties>, <https://docs.papermc.io/paper/reference/server-properties/>

#### `plugin-worldguard-use-player-move-event` WorldGuard: use-player-move-event true to false

- **What:** use-player-move-event is true in plugins/WorldGuard/config.yml.
- **Why:** Turn it off only if you use none of the movement-based flags (greeting, farewell, heal, feed and similar), since they stop working without it.
- **Measured effect:** not measured (plugin settings are not benchmarked)
- **Gameplay impact:** high. Changes how the game plays. Only change it on purpose.
- **Change:** Stop the server, set use-player-move-event to false in plugins/WorldGuard/config.yml, and start it again.
- **Apply:** by hand. Plugin configs are not edited automatically: many plugins save their config on shutdown and would undo it.

Sources: <https://worldguard.enginehub.org/en/latest/config/>

## Start script lines

The plugin never edits your start script. Copy the lines you want. Heap 1792M out of 3 GB: 800 MB for the JVM outside the heap (an estimate, not measured yet) and 256 MB reserve.

### Aikar's flags (what Paper recommends)

```sh
#!/bin/sh
# Start script for a Minecraft server. Heap 1792M.
cd "$(dirname "$0")"
exec java \
  -Xms1792M -Xmx1792M -XX:+UseG1GC \
  -XX:+UnlockExperimentalVMOptions -XX:+DisableExplicitGC -XX:+AlwaysPreTouch \
  -XX:G1NewSizePercent=30 -XX:G1MaxNewSizePercent=40 -XX:G1HeapRegionSize=8M \
  -XX:G1ReservePercent=20 -XX:G1MixedGCCountTarget=4 -XX:InitiatingHeapOccupancyPercent=15 \
  -XX:G1MixedGCLiveThresholdPercent=90 -XX:G1RSetUpdatingPauseTimePercent=5 -XX:SurvivorRatio=32 \
  -XX:+PerfDisableSharedMem -XX:MaxTenuringThreshold=1 -XX:+UseCompactObjectHeaders \
  -jar server.jar --nogui
```

<details><summary>Windows (.bat)</summary>

```bat
@echo off
rem Start script for a Minecraft server. Heap 1792M.
java ^
  -Xms1792M -Xmx1792M -XX:+UseG1GC ^
  -XX:+UnlockExperimentalVMOptions -XX:+DisableExplicitGC -XX:+AlwaysPreTouch ^
  -XX:G1NewSizePercent=30 -XX:G1MaxNewSizePercent=40 -XX:G1HeapRegionSize=8M ^
  -XX:G1ReservePercent=20 -XX:G1MixedGCCountTarget=4 -XX:InitiatingHeapOccupancyPercent=15 ^
  -XX:G1MixedGCLiveThresholdPercent=90 -XX:G1RSetUpdatingPauseTimePercent=5 -XX:SurvivorRatio=32 ^
  -XX:+PerfDisableSharedMem -XX:MaxTenuringThreshold=1 -XX:+UseCompactObjectHeaders ^
  -jar server.jar --nogui
pause
```

</details>

### Java defaults (what PaperMC says to try first on a modern JVM)

```sh
#!/bin/sh
# Start script for a Minecraft server. Heap 1792M.
cd "$(dirname "$0")"
exec java \
  -Xms1792M -Xmx1792M \
  -jar server.jar --nogui
```

<details><summary>Windows (.bat)</summary>

```bat
@echo off
rem Start script for a Minecraft server. Heap 1792M.
java ^
  -Xms1792M -Xmx1792M ^
  -jar server.jar --nogui
pause
```

</details>

### Generational ZGC (low pauses, needs spare cores)

```sh
#!/bin/sh
# Start script for a Minecraft server. Heap 1792M.
cd "$(dirname "$0")"
exec java \
  -Xms1792M -Xmx1792M -XX:+UseZGC \
  -XX:+AlwaysPreTouch -XX:+UseCompactObjectHeaders \
  -jar server.jar --nogui
```

<details><summary>Windows (.bat)</summary>

```bat
@echo off
rem Start script for a Minecraft server. Heap 1792M.
java ^
  -Xms1792M -Xmx1792M -XX:+UseZGC ^
  -XX:+AlwaysPreTouch -XX:+UseCompactObjectHeaders ^
  -jar server.jar --nogui
pause
```

</details>

> ZGC uses extra threads. With fewer than 4 cores it competes with the server for CPU; G1 is usually the better choice here.

## Plugins

### Chunky 1.5.123

Status: maintained. Folia: supported. Docs: <https://github.com/pop4959/Chunky/wiki>

What can make it lag:

- Pregeneration rapidly loads, generates and unloads chunks, so heavy CPU and memory use during a run is expected.
- Slowdowns, crashes and deadlocks while pregenerating are often caused by other plugins, mods or data packs, such as a map plugin rendering at the same time.
- Letting generated chunks tick (chunky.tickingLoadDuration) can slow the server to a crawl or crash it.

| Setting | File | Now | Suggested | State |
|---|---|---|---|---|
| `update-interval` | config.yml | 1 | 10 | differs |
| `continue-on-restart` | config.yml | false | true | differs |

Tips:

- Pregenerate before players join; it is usually faster and has no gameplay impact.
- Start with a smaller radius such as 5000 and grow it later, because world size and generation time rise quickly with radius.
- Give the server at least 4 GB of RAM and use Aikar's flags, since pregeneration churns through memory.
- On Paper, raise the world generation worker threads while pregenerating (-DPaper.WorkerThreadCount=X or worker-threads in paper-global.yml), then set it back when done.
- Leave chunky.maxWorkingCount at 50 unless you know why; raising it can make generation unstable or crash the server.
- For clean map edges, pregenerate a bit past the world border (border radius plus view distance in blocks).

### CoreProtect 25.0

Status: maintained. Folia: supported. Docs: <https://docs.coreprotect.net/>

What can make it lag:

- Logged actions are queued and written to the database in batches by a consumer, so heavy logging means more writes and a faster-growing database.
- Hopper logging records every item a hopper moves, which on busy hopper chains is a constant stream of rows.
- Data is kept until you purge it (automatic purging is off by default), so the database grows forever on an active server.

| Setting | File | Now | Suggested | State |
|---|---|---|---|---|
| `hopper-transactions` | config.yml | true | false | differs |
| `water-flow` | config.yml | true | false | differs |
| `leaf-decay` | config.yml | true | false | differs |
| `auto-purge` | config.yml |  | 180d | not found |
| `database-type` | config.yml | duckdb | depends | info |

Tips:

- For worlds that don't need history (a resource or event world), copy config.yml to &lt;world&gt;.yml and turn logging off there.
- blacklist.txt can skip logging for chosen users, blocks or entities, for example #tnt or a farm mob.
- Run /co purge t:30d (or another age) to drop old data; #optimize also reclaims space on MySQL but can make the purge much slower.
- DuckDB's memory limit (duckdb-memory-limit, 512MB by default) covers only its buffer manager and lives outside the Java heap, so leave RAM headroom beyond -Xmx.
- Since 25.0, new installs use DuckDB; upgraded installs stay on SQLite or MySQL unless you change database-type yourself.

### LuckPerms 5.5.95

Status: maintained. Folia: supported. Docs: <https://luckperms.net/wiki>

Tips:

- LuckPerms has no performance tuning knobs worth changing; the options that matter are storage and syncing.
- The default H2 file database is fine for one server; for a network, use MariaDB (the config prefers it over MySQL) together with a messaging service.
- When a messaging service is set up, keep sync-minutes at -1 so LuckPerms does not poll the database.
- On remote storage without a messaging service, the config suggests a sync-minutes value around 3.

### WorldGuard 7.0.22+2435-44efcc1

Status: maintained. Folia: supported. Docs: <https://worldguard.enginehub.org/en/latest/>

What can make it lag:

- Region flags that depend on movement (greeting, farewell, heal, feed and a few others) make WorldGuard follow every player move, which costs a little CPU per moving player.
- With regions.high-frequency-flags on, WorldGuard runs region checks for very frequent events like fire spread and liquid flow, which the docs say can hurt with many players and many regions.
- By default every hopper item transfer goes through region protection, which adds up on hopper-heavy servers.
- Region storage in MySQL is deprecated and the docs say it has major issues.

| Setting | File | Now | Suggested | State |
|---|---|---|---|---|
| `regions.high-frequency-flags` | config.yml | false | false | ok |
| `event-handling.ignore-hopper-item-move-events` | config.yml | false | true | differs |
| `use-player-move-event` | config.yml | true | false | differs |
| `summary-on-start` | config.yml | true | false | differs |

Tips:

- Keep regions in the default YAML storage; WorldGuard's own docs advise never using SQL for regions and say SQL support will be removed.
- WorldGuard depends on the Bukkit version of WorldEdit, so a WorldEdit-compatible plugin must be installed alongside it.
- FastAsyncWorldEdit can take WorldEdit's place, because its plugin.yml declares that it provides WorldEdit.
- FAWE is a WorldEdit fork that its authors describe as much faster and lighter on memory, and other plugins that use the WorldEdit API benefit from it too.
- Plain WorldEdit ships with no cap on blocks changed per edit (limits.max-blocks-changed.default is -1), so consider setting a limit for non-admin players.

Not in the plugin profiles: WorldEdit.

## Worlds

| World | Type | Players | Loaded chunks | Entities | Block entities | View / simulation distance | Size on disk |
|---|---|---|---|---|---|---|---|
| world | normal | 0 | 36 | 266 | 130 | 10 / 10 | 225 KB |
| world_nether | nether | 0 | 0 | 0 | 0 | 10 / 10 | 2.4 MB |
| world_the_end | the_end | 0 | 0 | 0 | 0 | 10 / 10 | 2.1 MB |

**world** top entities: armor_stand 260, cow 4, fox 2. Top block entities: hopper 128, chest 1, spawner 1.

| Chunk | Blocks | Entities | Block entities | Hoppers | Most common |
|---|---|---|---|---|---|
| 0, 0 | 0, 0 | 260 | 128 | 128 | armor_stand (260) |
| 0, 2 | 0, 32 | 4 | 0 | 0 | cow (4) |
| -2, 1 | -32, 16 | 2 | 0 | 0 | fox (2) |
| 1, 0 | 16, 0 | 0 | 2 | 0 |  |

**world_nether** top entities: none. Top block entities: none.

**world_the_end** top entities: none. Top block entities: none.

## Settings checked

| Setting | File | Now | Suggested | Status |
|---|---|---|---|---|
| `view-distance` | server.properties | 10 | 8 | differs |
| `simulation-distance` | server.properties | 10 | 6 | differs |
| `entity-broadcast-range-percentage` | server.properties | 100 | 100 | ok |
| `network-compression-threshold` | server.properties | 256 | 256 | ok |
| `sync-chunk-writes` | server.properties | true | true | ok |
| `spawn-limits-monsters` | bukkit.yml | 70 | 50 | differs |
| `spawn-limits-animals` | bukkit.yml | 10 | 8 | differs |
| `spawn-limits-ambient` | bukkit.yml | 15 | 1 | differs |
| `spawn-limits-water-ambient` | bukkit.yml | 20 | 5 | differs |
| `ticks-per-monster-spawns` | bukkit.yml | 1 | 5 | differs |
| `chunk-gc-period` | bukkit.yml | 600 | 600 | ok |
| `connection-throttle` | bukkit.yml | 4000 | 4000 | ok |
| `activation-range-animals` | spigot.yml | 32 | 16 | differs |
| `activation-range-monsters` | spigot.yml | 32 | 24 | differs |
| `activation-range-villagers` | spigot.yml | 32 | 16 | differs |
| `activation-range-misc` | spigot.yml | 16 | 12 | differs |
| `tick-inactive-villagers` | spigot.yml | true | false | differs |
| `tracking-range-players` | spigot.yml | 128 | 128 | ok |
| `tracking-range-animals` | spigot.yml | 96 | 64 | differs |
| `tracking-range-monsters` | spigot.yml | 96 | 64 | differs |
| `merge-radius-item` | spigot.yml | 0.5 | 2.5 | differs |
| `merge-radius-exp` | spigot.yml | -1.0 | 3.0 | differs |
| `mob-spawn-range` | spigot.yml | 8 | 6 | differs |
| `hopper-transfer` | spigot.yml | 8 | 8 | ok |
| `hopper-check` | spigot.yml | 1 | 1 | ok |
| `nerf-spawner-mobs` | spigot.yml | false | false | ok |
| `chunk-send-rate` | config/paper-global.yml | 75.0 | 75.0 | ok |
| `chunk-generate-rate` | config/paper-global.yml | -1.0 | -1.0 | ok |
| `chunk-system-worker-threads` | config/paper-global.yml | -1 | -1 | ok |
| `max-entity-collisions` | config/paper-world-defaults.yml | 8 | 8 | ok |
| `despawn-ranges-monster` | config/paper-world-defaults.yml | hard default, soft default | soft 28, hard 96 | differs |
| `redstone-implementation` | config/paper-world-defaults.yml | VANILLA | ALTERNATE_CURRENT | differs |
| `optimize-explosions` | config/paper-world-defaults.yml | false | true | differs |
| `hopper-disable-move-event` | config/paper-world-defaults.yml | false | false | ok |
| `hopper-ignore-occluding-blocks` | config/paper-world-defaults.yml | false | false | ok |
| `entity-per-chunk-save-limit` | config/paper-world-defaults.yml | arrow -1, ender_pearl -1, experience_orb -1, fireball -1, small_fireball -1, snowball -1 | arrow 16, ender_pearl 8, experience_orb 16, fireball 8, small_fireball 8, snowball 8 | differs |
| `treasure-maps-villager-trade` | config/paper-world-defaults.yml | false | true | differs |
| `armor-stands-tick` | config/paper-world-defaults.yml | true | false | differs |
| `update-pathfinding-on-block-update` | config/paper-world-defaults.yml | true | false | differs |
| `grass-spread` | config/paper-world-defaults.yml | 1 | 4 | differs |

Guide: <https://claniel.github.io/minecraft-server-optimization/>. To measure a change under load, run the same stress test before and after it, for example with [ServerStressTest](https://github.com/Claniel/minecraft-server-stress-test).
