package net.okocraft.kansokusha.paper.builtin;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/**
 * The WorldEdit command that is being executed on the current thread.
 *
 * <p>WorldEdit runs a command inside the dispatch of its command event, so an edit session created while the scope is
 * open on the same thread was started by that command. Edit sessions created at any other time, such as a brush stroke
 * after a command, or on another thread, are not associated with it.</p>
 */
@ApiStatus.Internal
@NotNullByDefault
final class PaperWorldEditCommandScope {

    private record Scope(UUID playerId, String command) {
    }

    private final ThreadLocal<Scope> current = new ThreadLocal<>();

    void enter(UUID playerId, String command) {
        this.current.set(new Scope(Objects.requireNonNull(playerId, "playerId"), Objects.requireNonNull(command, "command")));
    }

    void exit() {
        this.current.remove();
    }

    /**
     * @return the command line of the open scope when it belongs to the player, otherwise {@code null}
     */
    @Nullable String commandOf(@Nullable UUID playerId) {
        var scope = this.current.get();
        return scope != null && scope.playerId().equals(playerId) ? scope.command() : null;
    }
}
