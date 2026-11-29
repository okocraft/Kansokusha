package net.okocraft.kansokusha.paper.builtin;

import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.event.platform.CommandEvent;
import com.sk89q.worldedit.extension.platform.Actor;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.world.block.BlockState;
import net.kyori.adventure.key.Key;
import net.okocraft.kansokusha.api.actor.PlayerActor;
import net.okocraft.kansokusha.api.event.EventSubmission;
import net.okocraft.kansokusha.api.position.BlockPosition;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

class PaperWorldEditAuditTest {

    private static final Instant OCCURRED_AT = Instant.parse("2026-11-30T00:00:00Z");
    private static final UUID ALICE = UUID.fromString("123e4567-e89b-12d3-a456-426614174001");
    private static final UUID BOB = UUID.fromString("123e4567-e89b-12d3-a456-426614174002");
    private static final Key WORLD = Key.key("example", "world");

    private final PaperBlockEventTestSupport.RecordingApi api = new PaperBlockEventTestSupport.RecordingApi();
    private final PaperWorldEditAudit audit = new PaperWorldEditAudit(
        this.api, PaperBlockEventTestSupport.SERVER_KEY, Clock.fixed(OCCURRED_AT, ZoneOffset.UTC));
    private final BlockState stone = Mockito.mock(BlockState.class);

    @Test
    void testSessionIsReportedOnceAfterTheQueuedWritesRan() throws Exception {
        var tracker = this.audit.wrap(this.changingExtent(), player(ALICE, "Alice"), WORLD);

        // WorldEdit assembles the commit first and runs the queued writes afterwards.
        var commit = tracker.commit();
        this.write(tracker, 1, 64, 2);
        this.write(tracker, 5, 70, -4);
        Assertions.assertTrue(this.api.submissions.isEmpty());

        Operations.completeBlindly(commit);

        var submission = this.only();
        Assertions.assertEquals(Key.key("worldedit", "edit"), submission.eventType());
        Assertions.assertEquals(OCCURRED_AT, submission.occurredAt());
        Assertions.assertEquals(new PlayerActor(ALICE), submission.actor());
        Assertions.assertEquals(WORLD, submission.worldKey());
        Assertions.assertEquals(new BlockPosition(3, 67, -1), submission.position());
        var payload = PaperPayloadNbtCodec.decode(submission.payload());
        Assertions.assertEquals(2, payload.getIntOr("blocks", -1));
        Assertions.assertEquals(1, payload.getIntOr("min_x", 0));
        Assertions.assertEquals(64, payload.getIntOr("min_y", 0));
        Assertions.assertEquals(-4, payload.getIntOr("min_z", 0));
        Assertions.assertEquals(5, payload.getIntOr("max_x", 0));
        Assertions.assertEquals(70, payload.getIntOr("max_y", 0));
        Assertions.assertEquals(2, payload.getIntOr("max_z", 0));
        Assertions.assertFalse(payload.contains("command"));
        Assertions.assertTrue(this.api.searchTexts.isEmpty());
    }

    @Test
    void testSessionsThatChangeNothingAreNotReported() throws Exception {
        var unchanged = Mockito.mock(Extent.class);
        Mockito.when(unchanged.setBlock(Mockito.any(BlockVector3.class), Mockito.any(BlockState.class))).thenReturn(false);
        var tracker = this.audit.wrap(unchanged, player(ALICE, "Alice"), WORLD);

        var commit = tracker.commit();
        Assertions.assertFalse(tracker.setBlock(BlockVector3.at(0, 0, 0), this.stone));
        Operations.completeBlindly(commit);

        Assertions.assertTrue(this.api.submissions.isEmpty());
    }

    @Test
    void testCommandOfThePlayerClassifiesSessionsStartedWhileItRuns() throws Exception {
        var alice = player(ALICE, "Alice");
        this.audit.onCommandStart(new CommandEvent(alice, "/undo 3"));
        // One command can create several sessions, such as undoing three edits.
        var first = this.audit.wrap(this.changingExtent(), alice, WORLD);
        var second = this.audit.wrap(this.changingExtent(), alice, WORLD);
        var otherPlayer = this.audit.wrap(this.changingExtent(), player(BOB, "Bob"), WORLD);
        var consoleLike = this.audit.wrap(this.changingExtent(), null, WORLD);
        this.audit.onCommandEnd(new CommandEvent(alice, "/undo 3"));

        for (var tracker : new Extent[]{first, second, otherPlayer, consoleLike}) {
            var commit = tracker.commit();
            this.write(tracker, 0, 0, 0);
            Operations.completeBlindly(commit);
        }

        Assertions.assertEquals(4, this.api.submissions.size());
        Assertions.assertEquals(2, this.api.searchTexts.size());
        Assertions.assertEquals("/undo 3", this.api.searchTexts.remove());
        Assertions.assertEquals("/undo 3", this.api.searchTexts.remove());
        var kinds = this.api.submissions.stream().map(submission -> submission.eventType().value()).toList();
        // Only Alice's sessions started inside her command; Bob's and the actor-less one are plain edits.
        Assertions.assertEquals(java.util.List.of("undo", "undo", "edit", "edit"), kinds);
    }

    @Test
    void testSessionAfterTheCommandIsNotAssociatedWithIt() throws Exception {
        var alice = player(ALICE, "Alice");
        this.audit.onCommandStart(new CommandEvent(alice, "//paste"));
        this.audit.onCommandEnd(new CommandEvent(alice, "//paste"));

        // A brush stroke right after the command starts its own session without any command.
        var brush = this.audit.wrap(this.changingExtent(), alice, WORLD);
        var commit = brush.commit();
        this.write(brush, 0, 0, 0);
        Operations.completeBlindly(commit);

        var submission = this.only();
        Assertions.assertEquals(Key.key("worldedit", "edit"), submission.eventType());
        Assertions.assertFalse(PaperPayloadNbtCodec.decode(submission.payload()).contains("command"));
        Assertions.assertTrue(this.api.searchTexts.isEmpty());
    }

    @Test
    void testSessionOnAnotherThreadIsNotAssociatedWithTheCommand() throws Exception {
        var alice = player(ALICE, "Alice");
        this.audit.onCommandStart(new CommandEvent(alice, "//set stone"));
        var wrapped = new AtomicReference<Extent>();
        var thread = new Thread(() -> wrapped.set(this.audit.wrap(this.changingExtent(), alice, WORLD)));
        thread.start();
        thread.join();
        this.audit.onCommandEnd(new CommandEvent(alice, "//set stone"));

        var tracker = wrapped.get();
        var commit = tracker.commit();
        this.write(tracker, 0, 0, 0);
        Operations.completeBlindly(commit);

        Assertions.assertFalse(PaperPayloadNbtCodec.decode(this.only().payload()).contains("command"));
    }

    @Test
    void testCommandsOfNonPlayersOpenNoScope() throws Exception {
        var console = Mockito.mock(Actor.class);
        Mockito.when(console.isPlayer()).thenReturn(false);
        this.audit.onCommandStart(new CommandEvent(console, "//set stone"));

        var tracker = this.audit.wrap(this.changingExtent(), player(ALICE, "Alice"), WORLD);
        var commit = tracker.commit();
        this.write(tracker, 0, 0, 0);
        Operations.completeBlindly(commit);

        Assertions.assertTrue(this.api.searchTexts.isEmpty());
        this.audit.onCommandEnd(new CommandEvent(console, "//set stone"));
    }

    private Extent changingExtent() {
        var extent = Mockito.mock(Extent.class);
        try {
            Mockito.when(extent.setBlock(Mockito.any(BlockVector3.class), Mockito.any(BlockState.class))).thenReturn(true);
        } catch (WorldEditException e) {
            throw new AssertionError(e);
        }
        return extent;
    }

    private void write(Extent tracker, int x, int y, int z) throws WorldEditException {
        Assertions.assertTrue(tracker.setBlock(BlockVector3.at(x, y, z), this.stone));
    }

    private EventSubmission only() throws IOException {
        Assertions.assertEquals(1, this.api.submissions.size());
        return this.api.submissions.remove();
    }

    private static Actor player(UUID id, String name) {
        var actor = Mockito.mock(Actor.class);
        Mockito.when(actor.isPlayer()).thenReturn(true);
        Mockito.when(actor.getUniqueId()).thenReturn(id);
        Mockito.when(actor.getName()).thenReturn(name);
        return actor;
    }
}
