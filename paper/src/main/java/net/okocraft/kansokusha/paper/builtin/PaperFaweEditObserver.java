package net.okocraft.kansokusha.paper.builtin;

import com.fastasyncworldedit.core.extent.processor.ProcessorScope;
import com.fastasyncworldedit.core.queue.IBatchProcessor;
import com.fastasyncworldedit.core.queue.IChunk;
import com.fastasyncworldedit.core.queue.IChunkGet;
import com.fastasyncworldedit.core.queue.IChunkSet;
import com.fastasyncworldedit.core.queue.IQueueExtent;
import com.sk89q.worldedit.extent.AbstractDelegateExtent;
import com.sk89q.worldedit.extent.Extent;
import net.okocraft.kansokusha.paper.builtin.PaperWorldEditAudit.Session;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;

/**
 * Counts the blocks that a FastAsyncWorldEdit edit session writes.
 *
 * <p>FAWE writes whole chunk sections from its own queue and does not route them through the extent that the edit
 * session event lets a listener replace (it discards extents that are not on its allow list), so the written sections
 * are read here by a post processor on that queue instead. A post processor is told about each chunk that was
 * written but never about the end of the session, so the session is reported once no chunk was written for
 * {@link #QUIET_PERIOD}.</p>
 */
@ApiStatus.Internal
@NotNullByDefault
final class PaperFaweEditObserver implements IBatchProcessor {

    static final Duration QUIET_PERIOD = Duration.ofSeconds(1);

    private static final int SECTION_BLOCKS = 16 * 16 * 16;

    private final PaperWorldEditAudit audit;
    private final Session session;
    private final PaperWorldEditChanges changes = new PaperWorldEditChanges();
    private final Runnable report = this::reportNow;

    private @Nullable Instant firstChangeAt;
    private @Nullable Instant lastChangeAt;
    private boolean checkScheduled;

    PaperFaweEditObserver(PaperWorldEditAudit audit, Session session) {
        this.audit = audit;
        this.session = session;
    }

    /** Attaches an observer to the queue behind {@code extent}; any other extent is left unobserved. */
    static void attach(Extent extent, PaperWorldEditAudit audit, Session session) {
        var current = extent;
        while (!(current instanceof IQueueExtent<?>) && current instanceof AbstractDelegateExtent delegate) {
            current = delegate.getExtent();
        }
        if (current instanceof IQueueExtent<?> queue) {
            queue.joinPost(new PaperFaweEditObserver(audit, session));
        }
    }

    @Override
    public IChunkSet processSet(IChunk chunk, IChunkGet get, IChunkSet set) {
        return set;
    }

    /**
     * Counts the blocks that the session wrote to the chunk. A block that already had the written state is counted
     * too: telling them apart would need what the world had before, which is not part of FAWE's contract here.
     */
    @Override
    public void postProcess(IChunk chunk, IChunkGet get, IChunkSet set) {
        if (this.audit.isClosed()) {
            return;
        }
        var counted = false;
        for (int layer = set.getMinSectionPosition(); layer <= set.getMaxSectionPosition(); layer++) {
            var after = set.hasSection(layer) ? set.loadIfPresent(layer) : null;
            if (after == null) {
                continue;
            }
            for (int index = 0; index < SECTION_BLOCKS; index++) {
                // 0 is "not written by this session" in a set.
                if (after[index] != 0) {
                    this.changes.add(
                        (chunk.getX() << 4) + (index & 15), (layer << 4) + (index >> 8), (chunk.getZ() << 4) + ((index >> 4) & 15)
                    );
                    counted = true;
                }
            }
        }
        if (counted) {
            this.touch();
        }
    }

    private synchronized void touch() {
        var now = this.audit.now();
        if (this.firstChangeAt == null) {
            this.firstChangeAt = now;
        }
        this.lastChangeAt = now;
        this.audit.track(this.report);
        if (!this.checkScheduled) {
            this.checkScheduled = true;
            this.audit.delay(QUIET_PERIOD, this::reportWhenQuiet);
        }
    }

    private void reportWhenQuiet() {
        synchronized (this) {
            var last = this.lastChangeAt;
            if (last != null) {
                var remaining = QUIET_PERIOD.minus(Duration.between(last, this.audit.now()));
                if (remaining.isPositive()) {
                    this.audit.delay(remaining, this::reportWhenQuiet);
                    return;
                }
            }
            this.checkScheduled = false;
        }
        this.reportNow();
    }

    /** Reports what has been counted so far. */
    private void reportNow() {
        Instant at;
        synchronized (this) {
            at = this.firstChangeAt;
            this.firstChangeAt = null;
            this.lastChangeAt = null;
        }
        this.audit.untrack(this.report);
        var snapshot = this.changes.drain();
        if (snapshot != null) {
            // A writer adds its blocks before touch() sets the time, so a drain that races with it can see blocks
            // while the time is already cleared. Reporting them late is better than losing them.
            this.audit.report(this.session, snapshot, at != null ? at : this.audit.now());
        }
    }

    @Override
    public Extent construct(Extent child) {
        return child;
    }

    @Override
    public ProcessorScope getScope() {
        return ProcessorScope.READING_BLOCKS;
    }
}
