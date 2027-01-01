---
name: kansokusha-search
description: Turn a Minecraft server admin's investigation request ("who broke this chest", "what did Alice do in the last hour", "who took the diamonds", "find chat messages containing X") into Kansokusha commands (`/kansokusha search`, `/kansokusha inspect`, `/kansokusha event`). Use it when the user asks how to look something up in the Kansokusha log, or when they describe an investigation in CoreProtect terms (`/co lookup`, `/co i`, `u:`, `t:`, `r:`, `a:`). Kansokusha has no rollback or restore; say so instead of inventing a command.
---

# Kansokusha: from an investigation to commands

Kansokusha logs player and world events into the DuckDB database of one Paper/Folia server or Velocity proxy. Read-only commands search that log. **There is no rollback, restore, undo, or purge.**

Answer in the language the user writes in. Give commands in code blocks, one per line, with placeholders replaced by the user's values. Keep the answer short: the command(s), what each part does, and what to do next.

## Workflow

1. **Identify the question.** Who did something, what happened at a place, what happened in a time window, or what was said.
2. **Collect the missing facts.** Ask only for what the command needs and the user has not given: the player name (or "anyone"), the time window, and the place (coordinates and world, or "around me"). If the user is in game and near the place, `radius` is enough. Do not guess coordinates, names, or times.
3. **Pick the action** from the table below. If no row fits, read `references/events.md`. `references/events.md` lists the built-in Paper/Folia and Velocity events only. Integration events use their own namespace, for example `worldedit:edit`, `fawe:edit` and `box:stock_change`, and other plugins can register more, so an event missing from the list may still exist. Ask the user to check the tab completion of `action`, or `/kansokusha admin health stored`, before saying it is not recorded.
4. **Write the command** using the grammar below. Start broad (a short time window, one action) and narrow down.
5. **Say what to do with the result**: click a row for the detail, use `[Next]` for the next page, or use `/kansokusha event <event-id>`.
6. **State limits** that affect the answer (see "What it cannot do").

## Command grammar

```text
/kansokusha search [condition ...]
/kansokusha event <event-id>
/kansokusha inspect [on|off]          (alias: /kansokusha i)
```

`/ka` is an alias for `/kansokusha` on Paper and Folia; on Velocity it is `/vka`, registered only when no other plugin or the proxy already uses that name.

Conditions are keyword-value pairs separated by spaces. Different conditions are combined with AND; the same keyword repeated is OR. Quote values that contain spaces: `filter "hello world"`.

| Condition | Meaning |
| --- | --- |
| `user <name>` | Player name, case-insensitive. Repeat for several players. |
| `actor-uuid <uuid>` | Player by UUID. |
| `actor-kind player\|entity\|block` | What kind of thing acted. |
| `actor-type <key>` | The entity or block type that acted, e.g. `minecraft:tnt`. |
| `action <name>` | Event type or category (see below). Repeat for several. `kansokusha:` may be omitted. |
| `time <duration>` | Relative window ending now. Units are `m`, `h`, `d`, `w`, combined without separators: `30m`, `2h`, `1w2d6h`. **No seconds, no decimals, no commas.** |
| `time <newer>-<older>` | A bounded relative window, e.g. `time 1h-2h`. |
| `time today` / `time yesterday` | A calendar day in the configured `search-time-zone`. |
| `from <date-or-datetime>` / `to <date-or-datetime>` | Absolute bounds. Cannot be combined with `time`. |
| `target <key>` (alias `include`) | The block, item, or entity type involved, e.g. `minecraft:diamond_ore`. |
| `filter <text>` | Substring of a chat message or a command line (case-insensitive, literal, not a prefix, not a regex). Only for chat and command events. |
| `world <key>` | World key, e.g. `minecraft:overworld`, `minecraft:the_nether`, `minecraft:the_end`. |
| `position <world> <x> <y> <z>` | Exactly one block. |
| `around <world> <x> <z> <radius>` | X/Z square around a center. Y is not limited. |
| `radius <n>` | Same as `around`, centered on the player who runs the command. **In-game Paper players only**; use `around` on the console and on Velocity. |
| `exclude <condition>` | Removes matches of any condition above, e.g. `exclude user Bob`, `exclude action chat`. |
| `order newest\|oldest` | Default `newest`. |
| `limit <n>` | Page size. Players: default 10, at most 50. Console: default 50, at most 1000. |
| `count` | Also show the total number of results and pages. Can be slow for wide searches. The total is omitted when the query includes event types the sender may not view. |

Searching with no conditions only prints a guide. A search with no `time` looks through everything still retained, so prefer to add one.

### `action` categories

| Category | Events |
| --- | --- |
| `block` | `block_break`, `block_place` |
| `-block` / `+block` | `block_break` / `block_place` |
| `container` | `container_transaction`, `container_pickup`, `container_transfer` |
| `item` | `item_drop`, `item_pickup` |
| `chat` | `paper_chat`, `velocity_chat` |
| `command` | `paper_player_command`, `paper_server_command`, `velocity_command` |
| `session` | `paper_join`, `paper_quit`, `paper_kick`, `velocity_post_login`, `velocity_disconnect`, `server_connected`, `backend_kick` |
| `death` / `kill` | `player_death` / `entity_death` |

A namespaced name such as `kansokusha:block_break` always means exactly that event. Other events are used by their name (`sign_change`, `block_interaction`, `explosion_block_change`, ...); the full list is in `references/events.md`.

## Intent to command

Replace the placeholders. Add `time ...` to every search, except when you want the whole retained history.

| The user wants to know | Command |
| --- | --- |
| What a player did recently | `/kansokusha search user <name> time 3h` |
| Who broke blocks here (they are standing there) | `/kansokusha search radius 10 action -block time 1d` |
| Who broke or placed blocks at a known place | `/kansokusha search around <world> <x> <z> <r> action block time 1d` |
| History of one block | `/kansokusha search position <world> <x> <y> <z> time 7d`, or stand there and use inspect mode |
| Who took items from / put items into a chest | `/kansokusha search position <world> <x> <y> <z> action container time 3d`, or inspect mode and right-click the chest |
| Who placed a specific block (TNT, lava bucket, a rare block) | `/kansokusha search action +block target minecraft:tnt time 3d` or `action bucket_empty target minecraft:lava_bucket` |
| Who mined a specific ore | `/kansokusha search action -block target minecraft:diamond_ore time 1d` |
| Who started a fire or primed TNT | `/kansokusha search action block_ignite action tnt_prime time 1d` |
| What blew up | `/kansokusha search action explosion_block_change around <world> <x> <z> <r> time 1d` |
| Who logged in or out, and when | `/kansokusha search user <name> action session time 1w` |
| Chat containing a word | `/kansokusha search action chat filter <word> time 1d` |
| Which commands a player ran | `/kansokusha search user <name> action command time 1d` |
| Who ran a specific command | `/kansokusha search action command filter "<command text>" time 1d` |
| Sign edits at a place | `/kansokusha search action sign_change around <world> <x> <z> <r> time 7d` |
| Who killed an entity / how a player died | `/kansokusha search action kill time 1d` / `/kansokusha search user <name> action death time 1d` |
| Deaths with the player's items | `/kansokusha search action death user <name>` then open the event detail |
| Who opened doors, chests, or levers | `/kansokusha search action block_interaction around <world> <x> <z> <r> time 1d` |
| Everything at a place except one player | `/kansokusha search position <world> <x> <y> <z> exclude user <name> time 7d` |
| How many events match | append `count` |
| The oldest events first | append `order oldest` |
| One event in detail | `/kansokusha event <event-id>` |

Inspect mode (Paper/Folia, needs `kansokusha.command.inspect`): `/kansokusha i` toggles it. Left-click a block to see its history. Right-click a chest, door, or sign to see that block; right-click another block to see the position beyond the clicked face; right-click a container (including a double chest) for its contents history. While it is on, clicks do not break, place, open, or use anything. Results are paged with [前へ]/[次へ] (`[Previous]`/`[Next]` in English), and `[すべての履歴を表示]` (`[View full history]`) opens the normal search when there are more than 10 results.

## Reading the result

- A row shows a relative time, the actor, a short action name, the target, an amount if any, and coordinates. Hovering shows the exact time, UUID, cause, and state difference. Clicking a row opens `/kansokusha event <event-id>`.
- Page with the `[Next]` and `[Previous]` links. There is no page-number argument.
- An action name describes an operation that was **attempted and not cancelled**. For example, `block_break` is a break that no plugin cancelled; it does not prove that the block was destroyed. Do not present a row as proof of more than the event type asserts (see `references/events.md`).
- `container_transaction` is the signed net change of the **container**. It does not say which slot or where the items went.
- Chat and command events store the original text, so `filter` matches what the player typed.

## What it cannot do

Say this plainly when it applies:

- **No rollback, restore, undo, preview, or purge.** Suggest a WorldEdit `//undo`, a backup, or manual repair. Old data is removed by retention settings, not by a command.
- **Only this server's log.** A proxy cannot search a backend's log, and a backend cannot search another backend's. There is no network-wide search.
- **Retention.** By default, `short` events (fire spread, natural block changes, fluid flow, hopper and dropper transfers, dispensers) are kept for 7 days, and chat and sessions for 30 days. Events older than the configured retention period are gone from search; archived events (`archive: true` policies) are Parquet files that Kansokusha does not search.
- **No radius in the console or on Velocity.** Use `around` or `position`.
- **No WorldEdit-selection radius**, no `#preview` or `#summary`, no `+container`/`-container`, no inventory-wide changes, no name-change history.
- **No seconds or decimals in `time`.** Use `m`, `h`, `d`, `w`.
- **No regular expressions or prefix matching in `filter`.**
- The user needs the permission for the command (`kansokusha.command.search`, `.event`, `.inspect`) and for each event type (`kansokusha.command.search.event.<event-type>`). Without the event-type permission, rows of that type do not appear, and an explicit `action` for it is rejected. Non-OP players need the permissions granted by their permission plugin.

## Users coming from CoreProtect

Translate their request with this table, then answer as above. The longer guide for people is `docs/coreprotect-guide.md` in the Kansokusha repository (Japanese). The `docs/` paths in this skill refer to that repository. This skill covers Paper/Folia and Velocity; the NeoForge build has its own `neoforge_*` events that are not described here.

| CoreProtect | Kansokusha |
| --- | --- |
| `/co i` | `/kansokusha i` |
| `/co lookup` (`/co l`) | `/kansokusha search` |
| `/co near` | `/kansokusha search radius 5 time <window>` (not an exact alias) |
| `u:Alice,Bob` | `user Alice user Bob` |
| `t:1d` / `t:1h-2h` | `time 1d` / `time 1h-2h` (no `s`, no commas, no decimals) |
| `r:10` | `radius 10` (centered on the player; not available in the console) |
| `r:#global` | no range condition |
| `r:#<world>` | `world minecraft:<world-key>` (the main world is `minecraft:overworld`, not its folder name; check the completion) |
| `r:#worldedit` | not available |
| `a:block`, `a:-block`, `a:+block` | `action block`, `action -block`, `action +block` |
| `a:container`, `+container`, `-container` | `action container` (no direction split) |
| `a:click` | `action block_interaction` |
| `a:chat`, `a:command`, `a:session` | `action chat`, `action command`, `action session` |
| `a:kill` | `action kill` (and `action death` for player deaths) |
| `a:sign` | `action sign_change` |
| `a:item`, `+item`, `-item` | `action item`, `action item_pickup`, `action item_drop` |
| `a:spawn` | `action entity_spawn` (entities placed by a player, such as armor stands and boats: `action entity_place`) |
| `a:+session`, `a:-session` | `action paper_join`, `action paper_quit` |
| `a:username`, `a:inventory` | not available |
| `i:stone,dirt` | `target minecraft:stone target minecraft:dirt` |
| `e:stone` | `exclude target minecraft:stone` |
| `f:text` (prefix; chat, command and sign) | `filter text` (substring; chat and command text only, sign text cannot be searched) |
| `u:#tnt`, `u:#creeper` | `actor-kind entity actor-type minecraft:tnt`, and look at `tnt_prime` / `explosion_block_change` |
| `u:#fire`, `u:#explosion` | no equivalent; use `action block_ignite` / `action explosion_block_change` |
| `#count` | `count` |
| `/co rollback`, `restore`, `undo`, `purge` | not available |

## Database and operations questions

`/kansokusha admin health` shows the database state (`kansokusha.command.admin.health`). `/kansokusha admin health stored` breaks it down by event type; `/kansokusha admin health daily [event-type]` shows up to the 60 most recent days that have events. The database file does not shrink when expired events are deleted. For the design, retention, and time-zone behavior, see `docs/search.md`, `docs/design.md`, and the README.

## Do not

- Invent conditions, actions, or flags that are not in this file. If you are not sure, say so and point to `/kansokusha search` (the in-game guide) or `docs/search.md`.
- Promise that an event was recorded. Check `references/events.md` and the retention period first.
- Suggest `radius` to someone who is on the console or Velocity.
- Suggest a command that modifies the world or the log. Every command above is read-only (inspect mode only cancels the click actions).
