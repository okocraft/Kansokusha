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
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Records a summary event for each WorldEdit edit session.
 *
 * <p>WorldEdit routes the session's writes through the extent that the edit session event lets a listener replace,
 * so the block count and bounds are reported once the queued writes have run. FastAsyncWorldEdit writes through its
 * own queue and ignores that extent, so it is not supported.</p>
 */
@ApiStatus.Internal
@NotNullByDefault
public final class PaperWorldEditAudit {

    private final KansokushaApi api;
    private final EventSearchBackend searchBackend;
    private final Key serverKey;
    private final Logger logger;
    private final Clock clock;
    private final PaperWorldEditCommandScope commandScope = new PaperWorldEditCommandScope();

    PaperWorldEditAudit(KansokushaApi api, Key serverKey, Logger logger, Clock clock) {
        this.api = Objects.requireNonNull(api, "api");
        this.searchBackend = EventSearchBackend.require(api);
        this.serverKey = Objects.requireNonNull(serverKey, "serverKey");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Registers the WorldEdit event subscribers.
     *
     * @return an action that unregisters the subscribers
     */
    public static Runnable subscribe(Plugin plugin, KansokushaApi api, Key serverKey) {
        var audit = new PaperWorldEditAudit(api, serverKey, plugin.getLogger(), Clock.systemUTC());
        var bus = WorldEdit.getInstance().getEventBus();
        bus.register(audit);
        plugin.getLogger().info("Recording WorldEdit edit sessions.");
        return () -> bus.unregister(audit);
    }

    /** Opens the command scope before WorldEdit runs the command. */
    @Subscribe(priority = EventHandler.Priority.VERY_EARLY)
    public void onCommandStart(CommandEvent event) {
        var actor = event.getActor();
        if (actor != null && actor.isPlayer()) {
            this.commandScope.enter(actor.getUniqueId(), event.getArguments());
        }
    }

    /** Closes the scope after the command ran, even when it was cancelled or failed. */
    @Subscribe(priority = EventHandler.Priority.VERY_LATE)
    public void onCommandEnd(CommandEvent event) {
        this.commandScope.exit();
    }

    @Subscribe(priority = EventHandler.Priority.VERY_LATE)
    public void onEditSession(EditSessionEvent event) {
        if (event.getStage() != EditSession.Stage.BEFORE_CHANGE || event.getWorld() == null) {
            return;
        }
        final org.bukkit.World world;
        try {
            world = BukkitAdapter.adapt(event.getWorld());
        } catch (IllegalArgumentException e) {
            // Not a server world, such as the extent of a clipboard.
            return;
        }

        // Only the immutable key of the world is read, so any thread that WorldEdit runs on is fine.
        event.setExtent(this.wrap(event.getExtent(), event.getActor(), PaperKansokusha.key(world.getKey())));
    }

    /**
     * Wraps the extent of a new edit session. The session is associated with the command that is being executed on
     * the current thread for the same player, if any.
     */
    Extent wrap(Extent extent, @Nullable Actor actor, Key worldKey) {
        UUID playerId = null;
        String actorName = null;
        String command = null;
        if (actor != null && actor.isPlayer()) {
            playerId = actor.getUniqueId();
            command = this.commandScope.commandOf(playerId);
        } else if (actor != null) {
            actorName = actor.getName();
        }
        return new Tracker(extent, this, new Session(PaperWorldEditOperation.of(command), command, playerId, actorName, worldKey));
    }

    private void report(Session session, Bounds bounds) {
        var payload = new CompoundTag();
        if (session.command() != null) {
            payload.putString("command", session.command());
        }
        if (session.actorName() != null) {
            payload.putString("actor_name", session.actorName());
        }
        payload.putInt("blocks", bounds.blocks());
        payload.putInt("min_x", bounds.minX());
        payload.putInt("min_y", bounds.minY());
        payload.putInt("min_z", bounds.minZ());
        payload.putInt("max_x", bounds.maxX());
        payload.putInt("max_y", bounds.maxY());
        payload.putInt("max_z", bounds.maxZ());

        var submission = new EventSubmission(
            session.operation().eventType(), PayloadGeneration.FIRST, this.clock.instant(), this.serverKey,
            session.worldKey(), bounds.center(),
            session.playerId() == null ? null : new PlayerActor(session.playerId()), null,
            PaperPayloadNbtCodec.encode(payload)
        );
        try {
            if (session.command() == null) {
                this.api.submit(submission);
            } else {
                this.searchBackend.submitSearchable(submission, session.command());
            }
        } catch (RuntimeException e) {
            this.logger.log(Level.WARNING, "Could not record a WorldEdit edit.", e);
        }
    }

    private record Session(PaperWorldEditOperation operation, @Nullable String command, @Nullable UUID playerId,
                           @Nullable String actorName, Key worldKey) {
    }

    private record Bounds(int blocks, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

        BlockPosition center() {
            return new BlockPosition(
                Math.floorDiv(this.minX + this.maxX, 2),
                Math.floorDiv(this.minY + this.maxY, 2),
                Math.floorDiv(this.minZ + this.maxZ, 2)
            );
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
                this.track(position);
            }
            return changed;
        }

        private synchronized void track(BlockVector3 position) {
            this.blocks++;
            this.minX = Math.min(this.minX, position.x());
            this.minY = Math.min(this.minY, position.y());
            this.minZ = Math.min(this.minZ, position.z());
            this.maxX = Math.max(this.maxX, position.x());
            this.maxY = Math.max(this.maxY, position.y());
            this.maxZ = Math.max(this.maxZ, position.z());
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
