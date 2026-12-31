# WorldEdit integration on Paper

When WorldEdit or FastAsyncWorldEdit (FAWE) is enabled on a Paper server, Kansokusha records a summary event for
each edit session. Neither is required; without them nothing is subscribed.

How the summary is made depends on the plugin:

- **WorldEdit** reports a session after its queued writes have run (see below for sessions that are
  flushed more than once).
- **FAWE** writes whole chunk sections from its own queue and discards extents that are not on its allow
  list, so the sections it has written are read from that queue. FAWE never signals the end of a session, so a
  session is reported once no chunk was written for a second. The event time is the first write, and a session
  that pauses for longer than that in the middle is reported as two events.

| Event type | Recorded for |
| --- | --- |
| `worldedit:edit` | Any edit session that is not one of the following, including brush strokes and edits made through the API by other plugins |
| `worldedit:paste` | Edit sessions started by the `paste` command |
| `worldedit:undo` | Edit sessions started by the `undo` command |
| `worldedit:redo` | Edit sessions started by the `redo` command |
| `fawe:edit` | Every edit session of FAWE, whichever command or tool created it |

When FAWE is enabled all sessions are `fawe:edit`, and no `worldedit:*` event is recorded.

The kind is chosen from the WorldEdit command that is being executed when the edit session is created:
WorldEdit runs a command inside the dispatch of its command event, so Kansokusha associates the command
with the edit sessions that the same player's command creates on the same thread, and with nothing else.
Sessions created at any other time (a brush stroke right after `//paste`, an API call by another plugin) or
on another thread (commands that WorldEdit runs asynchronously) are recorded as `worldedit:edit` without a
command rather than being attributed to a command that may not have caused them. The edit session event itself
carries neither a command nor a tool, so a brush stroke cannot be told apart from an API call.

FAWE runs the commands that edit blocks (`//set`, `//undo`, `//paste` and the like) on its own threads after the
command event returned, so the thread cannot be used to find the command, and no other way to attribute a session
to a command is reliable. `fawe:edit` therefore never has a command. To see what a player did, look at the
commands that the player ran just before the edit; they are recorded as `kansokusha:paper_player_command` events
(the original command line, including `//set stone` and the like):

```text
/kansokusha search user Alice time 10m order oldest
```

An edit without a command before it came from a brush, another plugin or a script. Commands run from the console
are `kansokusha:paper_server_command` events.

## Recorded data

- The player who ran the edit. Sessions without a player (console, scripts, other plugins) have no
  actor.
- The world and the centre of the changed range as the event position.
- Payload: `command` (when known, never for FAWE), `actor_name` (for sessions without a player), `blocks` and the
  `min_*` / `max_*` corners of the changed range. For WorldEdit `blocks` counts the blocks the edit really changed,
  so it can be lower than the "blocks affected" that WorldEdit replies with (a paste over identical blocks, for
  example). For FAWE it counts the blocks the session wrote, including those that already had the written state,
  because the state the world had before is not read. Sessions that write no blocks are not recorded.
- The command line of a WorldEdit event is also searchable text, so
  `/kansokusha search action worldedit:edit filter replace` finds edits by the command, pattern, mask or schematic
  name written in it.

One event is recorded each time WorldEdit commits the session's queued writes. A command or an API user
normally commits once per session, but code that flushes a session in the middle (`flushSession()`, changing the
reorder mode) produces one event per flush. Only block writes are observed: biome changes and entities pasted
without a block change are not recorded, and a position written more than once in a session counts once per
successful write.

Block contents are not stored. Use WorldEdit's own history (`//undo`) to restore blocks.

## Configuration

New configurations list the five types in the `audit` retention policy. Existing `config.yml` files
are left as they are, so add them to `retention.policies.audit.event-types` to keep them as long as
other audit events; otherwise they use `retention.default`.

```yaml
        - worldedit:edit
        - worldedit:paste
        - worldedit:undo
        - worldedit:redo
        - fawe:edit
```

Grant `kansokusha.command.search.event.worldedit:edit` (and the other types, such as `fawe:edit`) to groups that
should see the records. The position of an event is the centre of its range, which is not necessarily a changed
block, so `inspect` does not show these events; search them with `/kansokusha search action worldedit:edit` or `action fawe:edit`.
