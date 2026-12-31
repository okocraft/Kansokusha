package net.okocraft.kansokusha.paper.builtin;

import com.fastasyncworldedit.core.queue.IBatchProcessor;
import com.fastasyncworldedit.core.queue.IChunk;
import com.fastasyncworldedit.core.queue.IChunkGet;
import com.fastasyncworldedit.core.queue.IChunkSet;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.event.extent.EditSessionEvent;
import com.sk89q.worldedit.event.platform.CommandEvent;
import com.sk89q.worldedit.extension.platform.Actor;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.world.World;
import net.kyori.adventure.key.Key;
import net.okocraft.kansokusha.api.actor.PlayerActor;
import net.okocraft.kansokusha.api.event.EventSubmission;
import net.okocraft.kansokusha.api.position.BlockPosition;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.UUID;
import java.util.logging.Logger;

class PaperFaweEditObserverTest {

    private static final Instant START = Instant.parse("2026-11-30T00:00:00Z");
    private static final UUID ALICE = UUID.fromString("123e4567-e89b-12d3-a456-426614174001");
    private static final Key WORLD = Key.key("example", "world");
    private static final char AIR = 1;
    private static final char STONE = 7;

    private final PaperBlockEventTestSupport.RecordingApi api = new PaperBlockEventTestSupport.RecordingApi();
    private final MutableClock clock = new MutableClock(START);
    private final Queue<Runnable> delayed = new ArrayDeque<>();
    private final PaperWorldEditAudit audit = new PaperWorldEditAudit(
        this.api, PaperBlockEventTestSupport.SERVER_KEY, Logger.getAnonymousLogger(), this.clock, true,
        (delay, task) -> this.delayed.add(task));

    @Test
    void testChunksOfOneSessionAreReportedOnceAfterTheQuietPeriod() throws Exception {
        var processor = this.observe(player(ALICE));

        processor.postProcess(chunk(0, 0), world(), written(0, 0, STONE));
        this.clock.advance(Duration.ofMillis(200));
        processor.postProcess(chunk(1, -1), world(), written(0, 1, STONE));
        Assertions.assertTrue(this.api.submissions.isEmpty());

        this.clock.advance(PaperFaweEditObserver.QUIET_PERIOD);
        this.runDelayed();

        var submission = this.only();
        Assertions.assertEquals(Key.key("fawe", "edit"), submission.eventType());
        Assertions.assertEquals(START, submission.occurredAt());
        Assertions.assertEquals(new PlayerActor(ALICE), submission.actor());
        Assertions.assertEquals(new BlockPosition(8, 0, -8), submission.position());
        var payload = PaperPayloadNbtCodec.decode(submission.payload());
        Assertions.assertEquals(2, payload.getIntOr("blocks", -1));
        Assertions.assertEquals(0, payload.getIntOr("min_x", -1));
        Assertions.assertEquals(-16, payload.getIntOr("min_z", 1));
        Assertions.assertEquals(17, payload.getIntOr("max_x", -1));
        Assertions.assertEquals(0, payload.getIntOr("max_z", 1));
    }

    @Test
    void testBlockPositionsAreDerivedFromTheSectionIndex() throws Exception {
        var processor = this.observe(player(ALICE));
        // Index layout of a section is y << 8 | z << 4 | x; layer 2 starts at y = 32.
        var set = written(2, (3 << 8) | (5 << 4) | 9, STONE);

        processor.postProcess(chunk(-2, 4), world(), set);
        this.clock.advance(PaperFaweEditObserver.QUIET_PERIOD);
        this.runDelayed();

        var payload = PaperPayloadNbtCodec.decode(this.only().payload());
        Assertions.assertEquals(-32 + 9, payload.getIntOr("min_x", 0));
        Assertions.assertEquals(35, payload.getIntOr("min_y", 0));
        Assertions.assertEquals(64 + 5, payload.getIntOr("min_z", 0));
    }

    @Test
    void testChunkWrittenWithinTheQuietPeriodPostponesTheReport() throws Exception {
        var processor = this.observe(player(ALICE));

        processor.postProcess(chunk(0, 0), world(), written(0, 0, STONE));
        this.clock.advance(Duration.ofMillis(700));
        processor.postProcess(chunk(0, 1), world(), written(0, 0, STONE));
        this.clock.advance(Duration.ofMillis(700));
        this.runDelayed();
        Assertions.assertTrue(this.api.submissions.isEmpty());

        this.clock.advance(Duration.ofMillis(300));
        this.runDelayed();

        Assertions.assertEquals(2, PaperPayloadNbtCodec.decode(this.only().payload()).getIntOr("blocks", -1));
    }

    @Test
    void testPendingSessionIsReportedWhenTheAuditCloses() throws Exception {
        var processor = this.observe(player(ALICE));
        processor.postProcess(chunk(0, 0), world(), written(0, 0, STONE));

        this.audit.close();
        processor.postProcess(chunk(0, 1), world(), written(0, 0, STONE));
        this.clock.advance(PaperFaweEditObserver.QUIET_PERIOD);
        this.runDelayed();

        Assertions.assertEquals(1, PaperPayloadNbtCodec.decode(this.only().payload()).getIntOr("blocks", -1));
    }

    @Test
    void testSessionThatWritesAgainAfterBeingReportedIsReportedAgain() throws Exception {
        var processor = this.observe(player(ALICE));
        processor.postProcess(chunk(0, 0), world(), written(0, 0, STONE));
        this.clock.advance(PaperFaweEditObserver.QUIET_PERIOD);
        this.runDelayed();

        this.clock.advance(Duration.ofSeconds(30));
        processor.postProcess(chunk(0, 0), world(), written(0, 0, STONE));
        this.clock.advance(PaperFaweEditObserver.QUIET_PERIOD);
        this.runDelayed();

        Assertions.assertEquals(2, this.api.submissions.size());
    }

    @Test
    void testExtentThatIsNotAQueueIsLeftUnobserved() {
        var extent = Mockito.mock(Extent.class);
        var event = new EditSessionEvent(Mockito.mock(World.class), player(ALICE), -1, EditSession.Stage.BEFORE_CHANGE);
        event.setExtent(extent);

        PaperFaweEditObserver.attach(event.getExtent(), this.audit, this.audit.newSession(player(ALICE), WORLD));

        Mockito.verifyNoInteractions(extent);
    }

    @Test
    void testBlocksAreCountedWithoutReadingTheWorld() throws Exception {
        var processor = this.observe(player(ALICE));
        var world = world();

        processor.postProcess(chunk(0, 0), world, written(0, 0, STONE));
        this.clock.advance(PaperFaweEditObserver.QUIET_PERIOD);
        this.runDelayed();

        Mockito.verifyNoInteractions(world);
        Assertions.assertEquals(1, PaperPayloadNbtCodec.decode(this.only().payload()).getIntOr("blocks", -1));
    }

    @Test
    void testChunkWithoutWrittenBlocksIsNotReported() throws Exception {
        var processor = this.observe(player(ALICE));
        var set = Mockito.mock(IChunkSet.class);
        Mockito.when(set.getMinSectionPosition()).thenReturn(0);
        Mockito.when(set.getMaxSectionPosition()).thenReturn(1);

        processor.postProcess(chunk(0, 0), world(), set);

        Assertions.assertTrue(this.delayed.isEmpty());
        Assertions.assertTrue(this.api.submissions.isEmpty());
    }

    @Test
    void testSessionIsNotAttributedToACommand() throws Exception {
        var alice = player(ALICE);
        this.audit.onCommandStart(new CommandEvent(alice, "/undo 3"));
        this.audit.onCommandEnd(new CommandEvent(alice, "/undo 3"));

        var session = this.audit.newSession(alice, WORLD);
        new PaperFaweEditObserver(this.audit, session).postProcess(chunk(0, 0), world(), written(0, 0, STONE));
        this.clock.advance(PaperFaweEditObserver.QUIET_PERIOD);
        this.runDelayed();

        Assertions.assertEquals(PaperWorldEditOperation.FAWE_EDIT, session.operation());
        Assertions.assertNull(session.command());
        Assertions.assertFalse(PaperPayloadNbtCodec.decode(this.only().payload()).contains("command"));
    }

    private IBatchProcessor observe(Actor actor) {
        return new PaperFaweEditObserver(this.audit, this.audit.newSession(actor, WORLD));
    }

    private void runDelayed() {
        var tasks = this.delayed.toArray(Runnable[]::new);
        this.delayed.clear();
        for (var task : tasks) {
            task.run();
        }
    }

    private EventSubmission only() {
        Assertions.assertEquals(1, this.api.submissions.size());
        return this.api.submissions.remove();
    }

    private static IChunk chunk(int x, int z) {
        var chunk = Mockito.mock(IChunk.class);
        Mockito.when(chunk.getX()).thenReturn(x);
        Mockito.when(chunk.getZ()).thenReturn(z);
        return chunk;
    }

    /** The world's chunk, which the observer does not read. */
    private static IChunkGet world() {
        return Mockito.mock(IChunkGet.class);
    }

    /** A set that writes {@code state} at {@code index} of the section at {@code layer}. */
    private static IChunkSet written(int layer, int index, char state) {
        var set = Mockito.mock(IChunkSet.class);
        var blocks = new char[4096];
        blocks[index] = state;
        Mockito.when(set.getMinSectionPosition()).thenReturn(layer);
        Mockito.when(set.getMaxSectionPosition()).thenReturn(layer);
        Mockito.when(set.hasSection(layer)).thenReturn(true);
        Mockito.when(set.loadIfPresent(layer)).thenReturn(blocks);
        return set;
    }

    private static Actor player(UUID id) {
        var actor = Mockito.mock(Actor.class);
        Mockito.when(actor.isPlayer()).thenReturn(true);
        Mockito.when(actor.getUniqueId()).thenReturn(id);
        return actor;
    }

    private static final class MutableClock extends Clock {

        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            this.now = this.now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return this.now;
        }
    }
}
