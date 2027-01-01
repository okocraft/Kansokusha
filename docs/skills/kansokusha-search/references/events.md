# Built-in event types

Generated from `docs/v1-built-in-event-catalog.md` (the source of truth; parts of it are written in Japanese). Use the value in the first column with `action`. The `kansokusha:` namespace can be omitted.

The retention periods are set under `retention` in the server's `config.yml`: the bundled policies are `audit` (180 days, archived), `short` (7 days, deleted) and `box-stock` (30 days, archived, for Box stock events), and events in no policy use the `default` period (30 days, deleted). `session` in the catalog means the `default` period. A search cannot return events older than their retention period, so check the configured durations before promising that an old event can be found.

## Paper / Folia

| `action` value (`kansokusha:` may be omitted) | Retention policy | Boundary (what the record does and does not assert) |
| --- | --- | --- |
| `block_break` | `audit` | non-cancelled break attempt; later vanilla destruction success is not asserted |
| `block_place` | `audit` | non-cancelled + buildable placement attempt; final post-processing state is not asserted |
| `sign_change` | `audit` | current sign lines + final event lines |
| `bucket_empty` | `audit` | block-changing bucket operation |
| `bucket_fill` | `audit` | block-changing fill only; non-block `BlockFace.SELF` paths are excluded |
| `block_harvest` | `audit` | shearing is recorded as a harvest |
| `flower_pot_change` | `audit` | insert/remove |
| `block_ignite` | `audit` | ignition origin/cause; `SPREAD` is excluded and owned by `natural_block_change` |
| `block_burn` | `short` | fire-caused destruction; burning TNT is owned by `tnt_prime` while `tntExplodes` is true |
| `tnt_prime` | `audit` | accepted TNT prime while `tntExplodes` is true |
| `explosion_block_change` | `audit` | one submission per affected block; exploded TNT is owned by `tnt_prime` while `tntExplodes` is true, except for the Ender Dragon |
| `piston_move` | `audit` | piston movement; equal moves (same piston, action, direction, block and positions) are summed per 1-minute window into one event stamped with the window start and carrying `attempt_count` (events recorded before this have none and describe one move) |
| `entity_block_change` | `audit` | entity-caused block mutation |
| `natural_block_change` | `short` | natural/environmental change; destruction of blocks that no longer satisfy their NMS survival rule includes support-loss attachment breaks such as wall signs, torches and ladders |
| `fluid_change` | `short` | water/lava source → destination arrival only |
| `sponge_absorb` | `audit` | one submission per absorbed block |
| `ore_vein_found` | `audit` | first broken ore of a natural vein listed in `ore-vein.ores`; disabled when the list is empty |
| `block_fertilize` | `audit` | bone meal changes; grow/spread events fired during bone meal are also recorded as `natural_block_change` |
| `cauldron_level_change` | `audit` | player/entity/natural changes; the payload records `reason`, while actor identity stays in the common actor columns |
| `container_transfer` | `short` | non-cancelled transfer attempt, not a post-storage success signal; attempts with the same source, destination, initiator and item are summed into one event stamped with the window start (5 minutes when both inventories are hoppers, 15 seconds otherwise), carrying `attempt_count` and `item_amount` (events recorded before this have neither and describe one attempt) |
| `container_pickup` | `short` | world item → container pickup operation |
| `container_process` | `short` | furnace/brewing/campfire/crafter transformation boundary |
| `container_transaction` | `audit` | confirmed net item delta in a located non-player container after the accepted click/drag is applied |
| `craft_item` | `audit` | crafted item was actually picked up; pre-click recipe/matrix context is paired with the post-pickup item |
| `anvil_use` | `audit` | repair/combine/rename only when vanilla consumed the primary input |
| `smith_item` | `audit` | smithing only when vanilla consumed all three inputs |
| `enchant_item` | `audit` | enchanting only after the item actually changed; requirement and consumed levels are separate |
| `dispenser_dispense` | `short` | direct dispenser/dropper dispense operation only; later effects are not correlated |
| `item_drop` | `audit` | player → world item ownership transfer |
| `item_pickup` | `audit` | world item → player ownership transfer |
| `book_edit` | `audit` | previous/final book state |
| `lectern_change` | `audit` | insert/take only; page navigation is excluded |
| `player_trade` | `audit` | non-cancelled purchase attempt; trade success is not confirmed |
| `block_interaction` | `audit` | container/openable/powerable/sign/special-storage interaction and suspicious-block brushing; final state change is not asserted |
| `paper_join` | `session` | successful backend join; username and remote address |
| `paper_quit` | `session` | completed backend session end |
| `paper_kick` | `session` | accepted kick decision; a subsequent quit is intentionally separate |
| `player_world_change` | `session` | completed world state transition |
| `player_teleport` | `session` | accepted teleport operation; intentionally coexists with world change |
| `player_gamemode_change` | `audit` | accepted old → final-new transition |
| `player_spawn_change` | `audit` | effective player respawn-point set/clear boundary |
| `player_death` | `audit` | death context plus detached storage/armor/offhand inventory snapshot |
| `paper_chat` | `default` | original raw message only |
| `paper_player_command` | `audit` | original raw command line only |
| `paper_server_command` | `audit` | source descriptor + original raw command only; runs of the same command by the same command block are summed per 1-minute window into one event stamped with the window start and carrying `attempt_count` (console and rcon input is recorded one by one) |
| `entity_place` | `audit` | placing a hanging entity (painting, item frame) is recorded as this event |
| `entity_break` | `audit` | by-entity subclass is canonicalized into the same event type without duplicate submission |
| `entity_death` | `audit` | non-player deaths with a direct player killer, or villager/named/tamed/armor-stand targets |
| `entity_spawn` | `audit` | operation-like spawn reasons only; actor remains absent unless the source event directly exposes one |
| `armor_stand_manipulate` | `audit` | player armor-stand state change |
| `entity_leash_change` | `audit` | player leash/unleash |
| `item_frame_change` | `audit` | existing frame content/rotation change; the payload records the fixed state |
| `entity_tame` | `audit` | tame owner transition |
| `entity_name_change` | `audit` | player-driven entity rename |
| `gamerule_change` | `audit` | effective gamerule state change |
| `world_difficulty_change` | `audit` | effective world difficulty change |
| `world_border_change` | `audit` | transition start/state request; finish notification is excluded |
| `world_spawn_change` | `audit` | world-global spawn change |
| `whitelist_change` | `audit` | global toggle and profile add/remove |

## Velocity

| `action` value (`kansokusha:` may be omitted) | Retention policy | Boundary (what the record does and does not assert) |
| --- | --- | --- |
| `server_connected` | `session` | successful backend connection |
| `velocity_post_login` | `session` | successful proxy login |
| `velocity_disconnect` | `session` | proxy session end |
| `backend_kick` | `session` | backend kick plus Velocity final action |
| `velocity_chat` | `default` | original raw message only |
| `velocity_command` | `audit` | source descriptor + original raw command only |
| `backend_registry_change` | `audit` | runtime/reload-induced backend map changes after plugin initialization |
