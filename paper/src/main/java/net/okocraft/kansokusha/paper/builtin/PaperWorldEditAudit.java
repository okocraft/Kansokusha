package net.okocraft.kansokusha.paper.builtin;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.event.extent.EditSessionEvent;
import com.sk89q.worldedit.event.platform.CommandEvent;
import com.sk89q.worldedit.extension.platform.Actor;
import com.sk89q.worldedit.extent.AbstractDelegateExtent;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.function.operation.Operation;
import com.sk89q.worldedit.function.operation.OperationQueue;
import com.sk89q.worldedit.function.operation.RunContext;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.util.eventbus.EventHandler;
import com.sk89q.worldedit.util.eventbus.Subscribe;
import com.sk89q.worldedit.world.block.BlockStateHolder;
import net.kyori.adventure.key.Key;
import net.minecraft.nbt.CompoundTag;
import net.okocraft.kansokusha.api.KansokushaApi;
import net.okocraft.kansokusha.api.actor.PlayerActor;
import net.okocraft.kansokusha.api.event.EventSubmission;
import net.okocraft.kansokusha.api.event.PayloadGeneration;
import net.okocraft.kansokusha.api.position.BlockPosition;
import net.okocraft.kansokusha.common.search.EventSearchBackend;
import net.okocraft.kansokusha.paper.api.PaperKansokusha;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Records one summary event per WorldEdit or FastAsyncWorldEdit edit session.
 *
 * <p>Both plugins publish the same edit session event API. WorldEdit routes the session's writes through the extent
 * that the event lets a listener replace, so its sessions are reported with the block count and bounds once their
 * writes have run. FastAsyncWorldEdit writes through its own queue and ignores that extent, so its sessions are
 * reported when they start, without a block count, bounds or position.</p>
 */
@ApiStatus.Internal
@NotNullByDefault
public final class PaperWorldEditAudit {

    /** How long a command stays associated with edit sessions that start after it, for example queued FAWE edits. */
    static final long COMMAND_TTL_MILLIS = 30_000L;

    /** The plugin name of FastAsyncWorldEdit, whose edit sessions cannot be tracked block by block. */
    static final String FAWE_PLUGIN_NAME = "FastAsyncWorldEdit";

    private static final int COMMAND_CACHE_CLEANUP_SIZE = 256;

    private final KansokushaApi api;
    private final EventSearchBackend searchBackend;
    private final Key serverKey;
    private final String implementation;
    private final boolean trackBlocks;
    private final Clock clock;
    private final Map<UUID, PendingCommand> commands = new ConcurrentHashMap<>();

    private PaperWorldEditAudit(KansokushaApi api, Key serverKey, String implementation, Clock clock) {
        this.api = Objects.requireNonNull(api, "api");
        this.searchBackend = EventSearchBackend.require(api);
        this.serverKey = Objects.requireNonNull(serverKey, "serverKey");
        this.implementation = Objects.requireNonNull(implementation, "implementation");
        this.trackBlocks = !implementation.equals(FAWE_PLUGIN_NAME);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Registers the WorldEdit event subscribers.
     *
     * @param implementation the plugin name providing the API, recorded in the payload
     * @return an action that unregisters the subscribers
     */
    public static Runnable subscribe(Plugin plugin, KansokushaApi api, Key serverKey, String implementation) {
        var audit = new PaperWorldEditAudit(api, serverKey, implementation, Clock.systemUTC());
        var bus = WorldEdit.getInstance().getEventBus();
        bus.register(audit);
        plugin.getLogger().info("Recording " + implementation + " edit sessions.");
        return () -> bus.unregister(audit);
    }

    @Subscribe(priority = EventHandler.Priority.VERY_EARLY)
    public void onCommand(CommandEvent event) {
        var actor = event.getActor();
        if (actor == null || !actor.isPlayer()) {
            return;
        }
        var now = this.clock.millis();
        if (this.commands.size() >= COMMAND_CACHE_CLEANUP_SIZE) {
            this.commands.values().removeIf(command -> command.expired(now));
        }
        this.commands.put(actor.getUniqueId(), new PendingCommand(event.getArguments(), now));
    }

    @Subscribe(priority = EventHandler.Priority.VERY_LATE)
    public void onEditSession(EditSessionEvent event) {
        if (event.getStage() != EditSession.Stage.BEFORE_CHANGE) {
            return;
        }
        var actor = event.getActor();
        var world = event.getWorld();
        if (world == null) {
            return;
        }
        final org.bukkit.World bukkitWorld;
        try {
            bukkitWorld = BukkitAdapter.adapt(world);
        } catch (IllegalArgumentException e) {
            // Not a server world, such as a clipboard or an in-memory extent.
            return;
        }

        String command = null;
        UUID playerId = null;
        if (actor != null && actor.isPlayer()) {
            playerId = actor.getUniqueId();
            var pending = this.commands.get(playerId);
            if (pending != null && !pending.expired(this.clock.millis())) {
                command = pending.command();
            }
        }
        var session = new Session(
            PaperWorldEditOperation.of(command), command, actor, playerId, PaperKansokusha.key(bukkitWorld.getKey()));
        if (this.trackBlocks) {
            event.setExtent(new Tracker(event.getExtent(), this, session));
        } else {
            this.report(session, null);
        }
    }

    private void report(Session session, @Nullable Bounds bounds) {
        var payload = new CompoundTag();
        payload.putString("operation", session.operation.payloadName());
        payload.putString("implementation", this.implementation);
        if (session.command != null) {
            payload.putString("command", session.command);
        }
        if (session.actor != null && session.playerId == null) {
            payload.putString("actor_name", session.actor.getName());
        }
        BlockPosition position = null;
        if (bounds != null) {
            payload.putInt("blocks", bounds.blocks);
            payload.putInt("min_x", bounds.minX);
            payload.putInt("min_y", bounds.minY);
            payload.putInt("min_z", bounds.minZ);
            payload.putInt("max_x", bounds.maxX);
            payload.putInt("max_y", bounds.maxY);
            payload.putInt("max_z", bounds.maxZ);
            position = new BlockPosition(
                Math.floorDiv(bounds.minX + bounds.maxX, 2),
                Math.floorDiv(bounds.minY + bounds.maxY, 2),
                Math.floorDiv(bounds.minZ + bounds.maxZ, 2)
            );
        }

        var submission = new EventSubmission(
            session.operation.eventType(), PayloadGeneration.FIRST, this.clock.instant(), this.serverKey,
            session.worldKey, position, session.playerId == null ? null : new PlayerActor(session.playerId), null,
            PaperPayloadNbtCodec.encode(payload)
        );
        try {
            if (session.command == null) {
                this.api.submit(submission);
            } else {
                this.searchBackend.submitSearchable(submission, session.command);
            }
        } catch (RuntimeException e) {
            java.util.logging.Logger.getLogger("Kansokusha").log(Level.WARNING, "Could not record a WorldEdit edit.", e);
        }
    }

    private record Session(PaperWorldEditOperation operation, @Nullable String command, @Nullable Actor actor,
                           @Nullable UUID playerId, Key worldKey) {
    }

    private record Bounds(int blocks, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
    }

    private record PendingCommand(String command, long receivedAtMillis) {
        boolean expired(long nowMillis) {
            return nowMillis - this.receivedAtMillis > COMMAND_TTL_MILLIS;
        }
    }

    /**
     * Counts the blocks written through the session's extent chain and reports them once the writes have run.
     */
    private static final class Tracker extends AbstractDelegateExtent {

        private final PaperWorldEditAudit audit;
        private final Session session;

        private int blocks;
        private int minX = Integer.MAX_VALUE;
        private int minY = Integer.MAX_VALUE;
        private int minZ = Integer.MAX_VALUE;
        private int maxX = Integer.MIN_VALUE;
        private int maxY = Integer.MIN_VALUE;
        private int maxZ = Integer.MIN_VALUE;

        private Tracker(Extent extent, PaperWorldEditAudit audit, Session session) {
            super(extent);
            this.audit = audit;
            this.session = session;
        }

        @Override
        public <T extends BlockStateHolder<T>> boolean setBlock(BlockVector3 position, T block) throws WorldEditException {
            var changed = super.setBlock(position, block);
            if (changed) {
                this.track(position.x(), position.y(), position.z());
            }
            return changed;
        }

        private synchronized void track(int x, int y, int z) {
            this.blocks++;
            this.minX = Math.min(this.minX, x);
            this.minY = Math.min(this.minY, y);
            this.minZ = Math.min(this.minZ, z);
            this.maxX = Math.max(this.maxX, x);
            this.maxY = Math.max(this.maxY, y);
            this.maxZ = Math.max(this.maxZ, z);
        }

        /**
         * The edit session queues its writes and runs them after the commit chain is assembled, so the summary is
         * reported by an operation that runs behind the queued writes instead of while committing.
         */
        @Override
        protected Operation commitBefore() {
            var report = new Operation() {
                @Override
                public Operation resume(RunContext run) {
                    Tracker.this.flush();
                    return null;
                }

                @Override
                public void cancel() {
                    Tracker.this.flush();
                }
            };
            var inherited = super.commitBefore();
            return inherited == null ? report : new OperationQueue(inherited, report);
        }

        private void flush() {
            Bounds bounds;
            synchronized (this) {
                if (this.blocks == 0) {
                    return;
                }
                bounds = new Bounds(this.blocks, this.minX, this.minY, this.minZ, this.maxX, this.maxY, this.maxZ);
                this.blocks = 0;
                this.minX = Integer.MAX_VALUE;
                this.minY = Integer.MAX_VALUE;
                this.minZ = Integer.MAX_VALUE;
                this.maxX = Integer.MIN_VALUE;
                this.maxY = Integer.MIN_VALUE;
                this.maxZ = Integer.MIN_VALUE;
            }
            this.audit.report(this.session, bounds);
        }
    }
}
