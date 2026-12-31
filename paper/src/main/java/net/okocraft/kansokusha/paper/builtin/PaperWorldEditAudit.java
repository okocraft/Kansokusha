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
import net.okocraft.kansokusha.common.search.EventSearchBackend;
import net.okocraft.kansokusha.paper.api.PaperKansokusha;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Records a summary event for each WorldEdit edit session.
 *
 * <p>WorldEdit routes the session's writes through the extent that the edit session event lets a listener replace,
 * so the block count and bounds are reported once the queued writes have run. FastAsyncWorldEdit writes through its
 * own queue instead and is observed by {@link PaperFaweEditObserver}.</p>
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

    private final boolean fawe;
    private final Delay delay;
    // Not typed as the observer: this class is also used without FAWE, where the observer cannot be loaded.
    private final Set<Runnable> pending = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    /** Runs a task after a delay, off the server's tick threads. */
    @FunctionalInterface
    interface Delay {
        void run(Duration delay, Runnable task);
    }

    PaperWorldEditAudit(KansokushaApi api, Key serverKey, Logger logger, Clock clock, boolean fawe, Delay delay) {
        this.fawe = fawe;
        this.delay = Objects.requireNonNull(delay, "delay");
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
        var fawe = plugin.getServer().getPluginManager().isPluginEnabled("FastAsyncWorldEdit");
        Delay delay = (after, task) -> plugin.getServer().getAsyncScheduler()
            .runDelayed(plugin, scheduled -> task.run(), after.toMillis(), TimeUnit.MILLISECONDS);
        var audit = new PaperWorldEditAudit(api, serverKey, plugin.getLogger(), Clock.systemUTC(), fawe, delay);
        var bus = WorldEdit.getInstance().getEventBus();
        bus.register(audit);
        plugin.getLogger().info(fawe ? "Recording FastAsyncWorldEdit edit sessions." : "Recording WorldEdit edit sessions.");
        return () -> {
            bus.unregister(audit);
            audit.close();
        };
    }

    /** Reports what the observed FAWE sessions have counted so far and stops observing. */
    void close() {
        this.closed = true;
        this.pending.forEach(Runnable::run);
    }

    boolean isClosed() {
        return this.closed;
    }

    Instant now() {
        return this.clock.instant();
    }

    void delay(Duration after, Runnable task) {
        this.delay.run(after, task);
    }

    void track(Runnable report) {
        this.pending.add(report);
    }

    void untrack(Runnable report) {
        this.pending.remove(report);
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
        var session = this.newSession(event.getActor(), PaperKansokusha.key(world.getKey()));
        if (this.fawe) {
            // FAWE discards extents that are not on its allow list, so its sessions are observed in its queue.
            PaperFaweEditObserver.attach(event.getExtent(), this, session);
        } else {
            event.setExtent(this.wrap(event.getExtent(), session));
        }
    }

    Extent wrap(Extent extent, @Nullable Actor actor, Key worldKey) {
        return this.wrap(extent, this.newSession(actor, worldKey));
    }

    private Extent wrap(Extent extent, Session session) {
        return new Tracker(extent, this, session);
    }

    /**
     * Starts the record of a new edit session. The session is associated with the command that is being executed on
     * the current thread for the same player, if any.
     */
    Session newSession(@Nullable Actor actor, Key worldKey) {
        UUID playerId = null;
        String actorName = null;
        String command = null;
        if (actor != null && actor.isPlayer()) {
            playerId = actor.getUniqueId();
            // FAWE runs the commands that edit blocks on its own threads after the command event returned, so no
            // command can be told to have created its sessions.
            command = this.fawe ? null : this.commandScope.commandOf(playerId);
        } else if (actor != null) {
            actorName = actor.getName();
        }
        var operation = this.fawe ? PaperWorldEditOperation.FAWE_EDIT : PaperWorldEditOperation.of(command);
        return new Session(operation, command, playerId, actorName, worldKey);
    }

    void report(Session session, PaperWorldEditChanges.Snapshot bounds, Instant occurredAt) {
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
            session.operation().eventType(), PayloadGeneration.FIRST, occurredAt, this.serverKey,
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

    record Session(PaperWorldEditOperation operation, @Nullable String command, @Nullable UUID playerId,
                           @Nullable String actorName, Key worldKey) {
    }

    /**
     * Counts the blocks written through the session's extent chain and reports them once the writes have run.
     */
    private static final class Tracker extends AbstractDelegateExtent {

        private final PaperWorldEditAudit audit;
        private final Session session;

        private final PaperWorldEditChanges changes = new PaperWorldEditChanges();

        private Tracker(Extent extent, PaperWorldEditAudit audit, Session session) {
            super(extent);
            this.audit = audit;
            this.session = session;
        }

        @Override
        public <T extends BlockStateHolder<T>> boolean setBlock(BlockVector3 position, T block) throws WorldEditException {
            var changed = super.setBlock(position, block);
            if (changed) {
                this.changes.add(position.x(), position.y(), position.z());
            }
            return changed;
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
            var snapshot = this.changes.drain();
            if (snapshot != null) {
                this.audit.report(this.session, snapshot, this.audit.now());
            }
        }
    }
}
