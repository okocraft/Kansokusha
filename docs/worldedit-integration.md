# WorldEdit / FastAsyncWorldEdit integration on Paper

When WorldEdit or FastAsyncWorldEdit is enabled on a Paper server, Kansokusha records one summary
event per edit session. FastAsyncWorldEdit is preferred when both are present, because it provides
the WorldEdit API classes itself. Neither plugin is required; without them nothing is subscribed.

| Event type | Recorded for |
| --- | --- |
| `worldedit:edit` | Any edit session that is not one of the following, including brush strokes and edits made through the API by other plugins |
| `worldedit:paste` | Edit sessions started by the `paste` command |
| `worldedit:undo` | Edit sessions started by the `undo` command |
| `worldedit:redo` | Edit sessions started by the `redo` command |

The kind is chosen from the last WorldEdit command line the player entered (at most 30 seconds
earlier). The edit session event itself carries neither a command nor a tool, so a tool such as a
brush cannot be told apart from an API call and is recorded as `worldedit:edit` without a command.

## Recorded data

- The player who ran the edit. Sessions without a player (console, scripts, other plugins) have no
  actor.
- The world.
- Payload: `operation`, `implementation` (`WorldEdit` or `FastAsyncWorldEdit`) and `command` (when
  known).
- The command line is also searchable text, so `/kansokusha search action worldedit:edit filter replace`
  finds edits by the command, pattern, mask or schematic name written in it.

The two plugins differ in how much of the change can be observed:

| | WorldEdit | FastAsyncWorldEdit |
| --- | --- | --- |
| When it is recorded | After the session's writes have run | When the session starts |
| `blocks` and the `min_*` / `max_*` corners | Recorded; the centre of the range is the event position | Not recorded; the event has no position |
| Sessions that change nothing | Not recorded | Recorded |

WorldEdit lets a listener replace the extent its session writes through, which Kansokusha uses to
count the changed blocks. FastAsyncWorldEdit writes through its own queue and does not use that
extent, so only the start of the session can be observed.

Block contents are not stored. Use the plugin's own history (`//undo`, FAWE history) to restore
blocks.

## Configuration

New configurations list the four types in the `audit` retention policy. Existing `config.yml` files
are left as they are, so add them to `retention.policies.audit.event-types` to keep them as long as
other audit events; otherwise they use `retention.default`.

```yaml
        - worldedit:edit
        - worldedit:paste
        - worldedit:undo
        - worldedit:redo
```

Grant `kansokusha.command.search.event.worldedit:edit` (and the other three types) to groups that
should see the records. `inspect` matches exact block coordinates only and does not show these
events; search them with `/kansokusha search action worldedit:edit`.
