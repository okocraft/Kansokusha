package net.okocraft.kansokusha.paper.builtin;

import net.kyori.adventure.key.Key;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;

/**
 * The kind of a WorldEdit edit session, derived from the command that created it.
 *
 * <p>The edit session event carries no command or tool, so sessions that no recognized command created,
 * such as brush strokes and API calls, are {@link #EDIT}. FastAsyncWorldEdit runs its commands on its own threads,
 * so its sessions are never attributed to a command and are always {@link #FAWE_EDIT}.</p>
 */
@ApiStatus.Internal
@NotNullByDefault
public enum PaperWorldEditOperation {

    EDIT("edit"),
    PASTE("paste"),
    UNDO("undo"),
    REDO("redo"),
    FAWE_EDIT(Key.key("fawe", "edit"));

    public static final List<Key> EVENT_TYPES = List.of(
        EDIT.eventType(), PASTE.eventType(), UNDO.eventType(), REDO.eventType(), FAWE_EDIT.eventType());

    private final Key eventType;

    PaperWorldEditOperation(String name) {
        this(Key.key("worldedit", name));
    }

    PaperWorldEditOperation(Key eventType) {
        this.eventType = eventType;
    }

    Key eventType() {
        return this.eventType;
    }

    /**
     * @param command the command line that WorldEdit received, or {@code null} when none preceded the session
     */
    static PaperWorldEditOperation of(@Nullable String command) {
        if (command == null) {
            return EDIT;
        }
        var name = commandName(command);
        return switch (name) {
            case "paste" -> PASTE;
            case "undo" -> UNDO;
            case "redo" -> REDO;
            default -> EDIT;
        };
    }

    /**
     * The first word of a command line without leading slashes or a {@code worldedit:} style namespace, in lower case.
     */
    static String commandName(String command) {
        var line = command.strip();
        var start = 0;
        while (start < line.length() && line.charAt(start) == '/') {
            start++;
        }
        var end = start;
        while (end < line.length() && !Character.isWhitespace(line.charAt(end))) {
            end++;
        }
        var name = line.substring(start, end).toLowerCase(Locale.ROOT);
        var namespace = name.indexOf(':');
        return namespace < 0 ? name : name.substring(namespace + 1);
    }
}
