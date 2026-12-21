# SkyStats

Vanilla statistics, leaderboards and medals in inventory menus for Paper and Folia.
All plugin text is English. Minecraft item and spawn-egg names use the player's
client language. SkyStats reads existing statistics and never counts gameplay events.

## v2.5.1-BETA

- The **Player ranking** button at footer slot `51` is now always shown in
  statistics category views (your view, other players' views, and the server view),
  not only in the server view. Returning with Back brings you back to the
  originating category page.

### Previous release: v2.5.0-BETA

- Added a **Player ranking** leaderboard for every category in the Server view:
  - Server hub category tooltips now preview the `#1` category leader (including
    tie counts) and point to both individual statistics and the player ranking.
  - Inside any server category (`Server: <category>`), footer slot `51` shows a
    **Player ranking** button with the top three players and your own rank.
    Clicking it opens the full paginated player-only leaderboard for that category
    (most blocks mined, most entities killed, longest distance traveled, etc.).
  - Inside the player leaderboard, footer slot `51` switches back to **Show statistics**
    without creating Back ping-pong loops; clicking any player opens their profile
    and returns to the exact ranking page on Back.
  - Rankings show each player's total, share of the server total and hourly rate
    (except Play time). `Play time` ranks by Time played (avoiding overlapping
    timers) and `Combat` ranks by Damage dealt (avoiding incompatible units).
    Category totals do not award duplicate medals.

### Previous release: v2.4.1-BETA

- Unified `/stats` and `/advancements` into a single `MenuRenderer` with an
  identical 9-slot footer bar on every screen:
  - `45`: Back / Close (never adjacent to Previous page)
  - `46`: Context / Summary info card (totals, server share & hourly rates
    combined on statistics category and detail screens)
  - `47`: Universal Scope switch (`Your view` / `Player view` ↔ `Server view`)
    using the same emerald / diamond / gold color language as side borders
  - `48` / `49` / `50`: Previous page / Page & status / Next page
  - `51`: Primary action (domain switch `Statistics ↔ Advancements` on hubs,
    Filter on advancement lists, Medal-tier jump on medal profiles)
  - `52`: Secondary action (Sort on advancement categories, Parent or Player's
    advancements on advancement details)
  - `53`: Refresh
- Eliminated duplicate buttons across both hubs:
  - `/stats` center (`22`): Medal profile (personal) / Medal ranking (server).
  - `/advancements` center (`22`): Missing Advancements (personal) / Completion
    Leaderboard (server), with All Advancements centered directly below (`31`).
  - Custom datapacks with more than 5 advancement tabs fall back cleanly to a
    paginated hub that preserves Missing/Leaderboard and All Advancements shortcuts.
- Consistent in-place switching with zero Back ping-pong:
  - Switching Scope or Domain on hubs preserves `returnTo` and cached targets.
  - Switching Scope in categories moves cleanly between matching scope hubs.
  - Switching Scope on statistic details or advancement details preserves the
    parent route (or returns straight to the comparison view when opened from one).

### Previous release: v2.4.0-BETA

- Added a complete read-only **Vanilla Advancement Tracker** via `/advancements`
  (aliases: `/adv`, `/advance`), supporting optional `<name>` or `<UUID>` lookup.
- Seamless cross-menu switching: open advancements directly from `/stats` (and
  `/stats <player>` for that player's advancements) and jump back to statistics
  from any advancement main menu.
- Browse all advancement categories (Vanilla tabs plus custom datapack tabs),
  **All Advancements**, and a **Missing Advancements** quick view sorted by
  highest progress first.
- Completed advancements are enchanted and display their exact completion date
  and time. Incomplete advancements are unenchanted and show a visual progress
  bar plus missing criteria previews. Every menu displays full Minecraft metadata:
  description, frame (`Task` / `Goal` / `Challenge`), hidden flag, parent,
  toast/chat-announce flags (in detail view), rewards (XP, recipes, loot tables)
  and technical ID.
- Toggle between **local** and **server** views from the main menu or inside any
  category. Server comparisons always list **all tracked players** (completed and
  incomplete), sorted by earliest completion first (`#1 Server First!` with exact
  timestamp and competition ranks), followed by incomplete players sorted by
  highest progress.
- Full checklist view shows missing criteria first, then awarded criteria with
  timestamps and OR-group alternatives. Includes a server-wide **Completion
  Leaderboard** ranked by completed advancements, server firsts, challenges and
  goals. Clicking any player in a comparison or leaderboard opens their checklist
  or advancements and returns to the exact page on Back.
- Supports both classic (`world/advancements`) and modern
  (`world/players/advancements`) storage, configured optionally via
  `advancements-directory` in `config.yml`. Reads live online progress safely on
  the player's entity scheduler for Folia and Paper/Spigot 1.18–26.3.

### Previous release: v2.3.1

- Click a player in the medal ranking to see their individual awards. Back returns
  to the same medal ranking page.

### Previous release v2.3.0

- Category footers show personal/server totals, your share of the server total and
  values relative to recorded play time. Click a personal statistic for the same
  comparison of that individual item. Comparisons are calculated only when opened.
- Personal categories remain usable while server comparisons load in the background.
  If the server comparison fails, personal values remain available.
- Personal medal profiles sort by gold, silver and bronze, then by descending
  statistic value. The bottom-right switch cycles to the first page of each medal type.
- Click a player in any leaderboard to open their statistics. Back returns to the
  same leaderboard and page, independently for every viewer. Medal profiles are
  available from the personal main menu.
- **Entities killed** includes player kills. **Deaths** includes deaths caused by
  players and mobs, plus unknown/environmental deaths calculated from Vanilla totals.
  Player kills have one canonical entry, so duplicate Vanilla representations do
  not award duplicate medals.
- The close button is an embedded red X head; Back uses a wooden arrow head.

### Previous release: v2.2.0-BETA

- Reviewed icons for every supported custom statistic: strider spawn egg, elytra,
  boat, minecart, mounts, workstations, combat, activities and timers.
- Separate **Items used** and **Blocks placed** categories.
- Removed the general-statistics menu and the empty additional-statistics button.
  Custom values now belong to Movement, Play time, Combat, Interactions or Activities.
- Player entities are excluded from both mob categories and their medal competitions.
  The separate Vanilla Player kills statistic remains available under Combat.
- Play time includes time since last death, time since last rest, world-open time
  and time sneaking. Timers remain visible at zero and display seconds.
- Emerald borders mark your statistics, diamond borders another player's statistics,
  and gold-ingot borders server statistics. Titles and information items identify
  the scope as well.
- Personal menus load independently of server aggregation. Personal refresh only
  reloads that profile; server rankings are requested when entering the server view.

## Commands and menus

- `/stats` opens your statistics.
- `/stats <name>` opens a known online or offline player's statistics.
- `/stats <UUID>` resolves ambiguous names, including after online-mode changes.
- `/advancements` (`/adv`, `/advance`) opens your advancements and progress.
- `/advancements <name>` or `/advancements <UUID>` opens a known player's advancements.
- `stats.use` and `stats.others` are granted to everyone by default.

Each inventory has 54 slots: 35 entries, ten side-border items, and a unified
9-slot footer bar shared across `/stats` and `/advancements`:
- `45` Back / Close
- `46` Context / Summary info card (totals, server share and hourly rates for
  stat categories and items; completion summary or advancement card for advancements)
- `47` Scope switch (`Your view` / `Player view` ↔ `Server view`)
- `48` / `49` / `50` Previous page / Page & status / Next page
- `51` Primary action (domain switch `Statistics ↔ Advancements` on hubs,
  `Player ranking ↔ Show statistics` in stat categories, Filter
  on advancement lists, Medal-tier jump on medal profiles)
- `52` Secondary action (Sort on advancement categories, Parent / Player's
  advancements on advancement details)
- `53` Refresh

The main statistics menu contains fourteen categories around the center button
(Medal profile on personal view, Medal ranking on server view). The advancements
hub uses the same symmetric design with Missing Advancements / Completion Leaderboard
in the center (`22`) and All Advancements below (`31`). Player names appear in
inventory titles, and in ranking entries where they identify competitors.

Personal categories sort by that player's values. Server categories sort by totals
over all known UUIDs, including offline players, and show the top three plus your
own position. Click a server statistic to open its full ranking. Click a statistic
ranking entry to open that player's personal main menu. Click a medal ranking
entry or the personal main menu's medal button to see that player's individual
awards. Back returns to the page where you opened the view.

Ties use competition ranks (`1, 1, 3`). Only positive values earn medals.
Medal rankings sort by total awards, then gold, silver and bronze; equal medal
counts share ranks. Each underlying statistic awards medals exactly once.

## Totals, comparisons and deaths

Category totals include every page. Count categories and movement use sums;
Play time uses Time played, since timers overlap. Combat mixes damage, kills
and raid counters, so it offers comparisons for individual statistics instead of
adding incompatible units. Hourly server rates use the combined play time of all
known players. Missing play time or a zero server total displays N/A.

Server comparisons use a cached server snapshot. A freshly opened personal
profile replaces that UUID's older snapshot values exactly once in its comparison.
Refresh rereads personal values and requests a server update subject to the
configured cooldown. Sorting and comparison work runs on data workers.

Vanilla does not store separate historical fall, void, lava or similar death
counts. **Unknown / environmental deaths** is the nonnegative difference between
total deaths and all entity-attributed deaths, including player-caused deaths.
Its tooltip explains this limitation. It has personal and server totals and a
leaderboard like other statistics. No gameplay event tracking or writes to Vanilla
statistics are introduced.

## Item uses and placements

Vanilla stores both under `minecraft:used`. SkyStats splits those existing keys:
block items and dedicated planting items (such as seeds, cocoa beans, redstone
and string) appear under Blocks placed. Tools, buckets, boats, armor, food and
other items appear under Items used. The same key never appears in both categories.

Vanilla does not separate different actions using the same item. Edible planting
items such as carrots, potatoes and berries therefore remain under Items used;
their counters cannot reliably identify how many were planted. Buckets likewise
remain item uses. No historical placement counts are invented and no new gameplay
tracking is introduced.

## Build and install

Java 17 or newer is required. The wrapper also requires Bash, curl, tar and
sha512sum, and downloads Maven and dependencies into the ignored `.tools/` folder:

```bash
./mvnw verify
```

Install `target/SkyStats-2.5.1-BETA.jar` in the server's `plugins/` folder,
replacing the previous SkyStats JAR, and restart the server normally.
No other plugins are required. Gson is shaded into an isolated package.
The plugin compiles against Spigot 1.18.2 with Java 17 bytecode; newer public
scheduler and profile APIs are accessed through compatibility adapters.

| Server | Java | Advancements | Verification |
| --- | --- | --- | --- |
| Paper 1.18, build 66 | 17 | 95 (5 categories) | PASS (See TESTING.md) |
| Paper 1.18.2, build 388 | 17 | 95 (5 categories) | PASS (See TESTING.md) |
| Paper 26.3, build 190 | 25.0.3 | 126 (5 categories) | PASS (See TESTING.md) |
| Folia 26.3, build 3 | 25.0.3 | 126 (5 categories) | PASS (See TESTING.md) |

Folia has no 1.18 release.

## Configuration

`plugins/SkyStats/config.yml` contains:

| Setting | Default | Purpose |
| --- | --- | --- |
| `stats-directory` | empty | Detect the primary world's shared statistics directory |
| `advancements-directory` | empty | Detect the primary world's shared advancements directory |
| `hide-zero-values` | `true` | Hide zero values, except the Play time timers |
| `cache-seconds` | `30` | Server-snapshot lifetime |
| `refresh-cooldown-seconds` | `5` | Minimum interval between expensive rebuilds and personal refreshes |
| `live-reads-per-tick` | `400` | Maximum statistic API reads per player per tick in a pending request |
| `live-read-timeout-seconds` | `30` | Timeout for live reads |
| `max-file-size-mib` | `16` | Per-file size limit |
| `max-player-files` | `100000` | Player-file limit per rebuild |
| `max-statistics-per-player` | `100000` | Per-file entry limit |
| `max-total-values` | `2000000` | Sparse-dataset limit before ranking allocation |

Statistics paths may be absolute or relative to the world container. Automatic
detection supports both `world/stats` and the modern `world/players/stats` layout.
Dimension paths resolve to shared world storage. Modern storage takes precedence
over leftover legacy folders, and a single directory is read.
Clear an explicitly configured legacy path when migrating to modern storage.
The server-root `usercache.json` is read independently of the world container.

## Freshness and data handling

Each personal opening or refresh rereads offline JSON or scans the online player's
live statistics on their entity scheduler. Personal requests and category entries
do not wait for other players or server leaderboards; comparison footers load
separately. Only an unresolved player name during initial
indexing may need the first server scan to finish.

Server snapshots are still cached, timestamped and protected by the configured
refresh cooldown. Online values replace the same UUID's disk values exactly once.
Live reads are spread across ticks; snapshots represent a sampling interval.
An initial server snapshot is prepared in the background at startup.
Navigation inside an open profile uses that profile's loaded values until Refresh.

JSON reads, sorting and aggregation run on data workers. Invalid files are skipped
with English warnings in server views. Missing directories, limits, disconnected
players and timeouts produce a visible error or warning. Unsupported statistic
IDs retain a readable fallback name and their technical ID. Known blocks without
inventory forms use corresponding items; mobs use spawn eggs or suitable alternatives.

Names missing from both caches are resolved through saved Bukkit player profiles
on a data worker and persisted in `plugins/SkyStats/players.json`.
Unknown names display as `Unknown (<UUID prefix>)`; placeholders are never saved
as names or offered in tab completion. UUID remains the primary identity.

SkyStats writes only configuration and its name cache. Vanilla statistics are
never changed. Player heads reuse login skins and resolve missing profiles
asynchronously, with bounded successful/failed caches. Late skin or data results
only update the still-open inventory. Navigation-arrow textures are embedded.

## Tests

`./mvnw verify` runs unit and regression tests. The separate integration suite
uses disposable local Paper/Folia worlds and a real network client:

```bash
python scripts/setup-test-servers.py --include-paper-1.18
python scripts/run-integration-tests.py paper-1.18 paper-1.18.2 paper-26.3 folia-26.3
```

The setup script leaves `eula=false` until the Minecraft EULA is explicitly
accepted. Existing local instances already have acceptance recorded.
Test instances bind only to localhost, use offline mode for synthetic identities
and contain deliberately generated statistics. They stop after testing.
See [TESTING.md](TESTING.md) for results, coverage and local Windows commands.

References: [Spigot Statistic API](https://hub.spigotmc.org/javadocs/spigot/org/bukkit/Statistic.html),
[Paper/Folia scheduling](https://docs.papermc.io/paper/dev/folia-support/),
[Red X head texture](https://minecraft-heads.com/custom-heads/head/9382-red-x).
