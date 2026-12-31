package net.okocraft.kansokusha.paper.builtin;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.event.extent.EditSessionEvent;
import com.sk89q.worldedit.event.platform.CommandEvent;
import com.sk89q.worldedit.extension.platform.Actor;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.world.World;
import com.sk89q.worldedit.world.block.BlockState;
import net.kyori.adventure.key.Key;
import net.minecraft.nbt.CompoundTag;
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
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

class PaperWorldEditAuditTest {

    private static final Instant OCCURRED_AT = Instant.parse("2026-11-30T00:00:00Z");
    private static final UUID ALICE = UUID.fromString("123e4567-e89b-12d3-a456-426614174001");
    private static final UUID BOB = UUID.fromString("123e4567-e89b-12d3-a456-426614174002");
    private static final Key WORLD = Key.key("example", "world");

    private final PaperBlockEventTestSupport.RecordingApi api = new PaperBlockEventTestSupport.RecordingApi();
    private final PaperWorldEditAudit audit = new PaperWorldEditAudit(
        this.api, PaperBlockEventTestSupport.SERVER_KEY, Logger.getAnonymousLogger(),
        Clock.fixed(OCCURRED_AT, ZoneOffset.UTC), false, (delay, task) -> {
            throw new AssertionError("WorldEdit sessions are reported without waiting");
        });
    private final BlockState stone = Mockito.mock(BlockState.class);

    @Test
    void testSessionIsReportedOnceAfterTheQueuedWritesRan() throws Exception {
        var session = this.audit.wrap(this.changingExtent(), player(ALICE), WORLD);

        // WorldEdit assembles the commit first and runs the queued writes afterwards.
        var commit = session.commit();
        this.write(session, 1, 64, 2);
        this.write(session, 5, 70, -4);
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
        Assertions.assertEquals(List.of(1, 64, -4), corner(payload, "min"));
        Assertions.assertEquals(List.of(5, 70, 2), corner(payload, "max"));
        Assertions.assertFalse(payload.contains("command"));
        Assertions.assertTrue(this.api.searchTexts.isEmpty());
    }

    @Test
    void testSessionThatChangesNothingIsNotReported() throws Exception {
        var unchanged = Mockito.mock(Extent.class);
        Mockito.when(unchanged.setBlock(Mockito.any(BlockVector3.class), Mockito.any(BlockState.class))).thenReturn(false);
        var session = this.audit.wrap(unchanged, player(ALICE), WORLD);

        var commit = session.commit();
        Assertions.assertFalse(session.setBlock(BlockVector3.at(0, 0, 0), this.stone));
        Operations.completeBlindly(commit);

        Assertions.assertTrue(this.api.submissions.isEmpty());
    }

    @Test
    void testSessionWithoutPlayerRecordsTheActorNameInsteadOfAPlayerActor() throws Exception {
        var script = Mockito.mock(Actor.class);
        Mockito.when(script.getName()).thenReturn("Script");

        this.commitOneWrite(this.audit.wrap(this.changingExtent(), script, WORLD));

        var submission = this.only();
        Assertions.assertNull(submission.actor());
        Assertions.assertEquals("Script", PaperPayloadNbtCodec.decode(submission.payload()).getStringOr("actor_name", ""));
    }

    @Test
    void testSessionsCreatedByTheCommandOfAPlayerAreClassifiedByIt() throws Exception {
        var alice = player(ALICE);
        this.audit.onCommandStart(new CommandEvent(alice, "/undo 3"));
        // One command can create several sessions, such as undoing three edits.
        var first = this.audit.wrap(this.changingExtent(), alice, WORLD);
        var second = this.audit.wrap(this.changingExtent(), alice, WORLD);
        this.audit.onCommandEnd(new CommandEvent(alice, "/undo 3"));

        this.commitOneWrite(first);
        this.commitOneWrite(second);

        Assertions.assertEquals(List.of("undo", "undo"), this.recordedTypes());
        Assertions.assertEquals(List.of("/undo 3", "/undo 3"), List.copyOf(this.api.searchTexts));
    }

    @Test
    void testSessionsOfOtherActorsAreNotAssociatedWithTheCommand() throws Exception {
        var alice = player(ALICE);
        this.audit.onCommandStart(new CommandEvent(alice, "/undo 3"));
        var otherPlayer = this.audit.wrap(this.changingExtent(), player(BOB), WORLD);
        var withoutActor = this.audit.wrap(this.changingExtent(), null, WORLD);
        this.audit.onCommandEnd(new CommandEvent(alice, "/undo 3"));

        this.commitOneWrite(otherPlayer);
        this.commitOneWrite(withoutActor);

        Assertions.assertEquals(List.of("edit", "edit"), this.recordedTypes());
        Assertions.assertTrue(this.api.searchTexts.isEmpty());
    }

    @Test
    void testSessionAfterTheCommandIsNotAssociatedWithIt() throws Exception {
        var alice = player(ALICE);
        this.audit.onCommandStart(new CommandEvent(alice, "//paste"));
        this.audit.onCommandEnd(new CommandEvent(alice, "//paste"));

        // A brush stroke right after the command creates its own session.
        this.commitOneWrite(this.audit.wrap(this.changingExtent(), alice, WORLD));

        Assertions.assertEquals(List.of("edit"), this.recordedTypes());
        Assertions.assertTrue(this.api.searchTexts.isEmpty());
    }

    @Test
    void testSessionOnAnotherThreadIsNotAssociatedWithTheCommand() throws Exception {
        var alice = player(ALICE);
        this.audit.onCommandStart(new CommandEvent(alice, "//set stone"));
        var wrapped = new Extent[1];
        var thread = new Thread(() -> wrapped[0] = this.audit.wrap(this.changingExtent(), alice, WORLD));
        thread.start();
        thread.join();
        this.audit.onCommandEnd(new CommandEvent(alice, "//set stone"));

        this.commitOneWrite(wrapped[0]);

        Assertions.assertEquals(List.of("edit"), this.recordedTypes());
        Assertions.assertTrue(this.api.searchTexts.isEmpty());
    }

    @Test
    void testCommandOfANonPlayerOpensNoScope() throws Exception {
        var console = Mockito.mock(Actor.class);
        this.audit.onCommandStart(new CommandEvent(console, "//set stone"));

        this.commitOneWrite(this.audit.wrap(this.changingExtent(), player(ALICE), WORLD));
        this.audit.onCommandEnd(new CommandEvent(console, "//set stone"));

        Assertions.assertEquals(List.of("edit"), this.recordedTypes());
        Assertions.assertTrue(this.api.searchTexts.isEmpty());
    }

    @Test
    void testEditSessionEventOtherThanBeforeChangeKeepsItsExtent() {
        var extent = Mockito.mock(Extent.class);
        for (var stage : List.of(EditSession.Stage.BEFORE_HISTORY, EditSession.Stage.BEFORE_REORDER)) {
            var event = new EditSessionEvent(Mockito.mock(World.class), player(ALICE), 0, stage);
            event.setExtent(extent);

            this.audit.onEditSession(event);

            Assertions.assertSame(extent, event.getExtent(), stage.name());
        }
    }

    @Test
    void testEditSessionWithoutWorldKeepsItsExtent() {
        var extent = Mockito.mock(Extent.class);
        var event = new EditSessionEvent(null, player(ALICE), 0, EditSession.Stage.BEFORE_CHANGE);
        event.setExtent(extent);

        this.audit.onEditSession(event);

        Assertions.assertSame(extent, event.getExtent());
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

    private void write(Extent session, int x, int y, int z) throws WorldEditException {
        Assertions.assertTrue(session.setBlock(BlockVector3.at(x, y, z), this.stone));
    }

    private void commitOneWrite(Extent session) throws WorldEditException {
        var commit = session.commit();
        this.write(session, 0, 0, 0);
        Operations.completeBlindly(commit);
    }

    private List<String> recordedTypes() {
        return this.api.submissions.stream().map(submission -> submission.eventType().value()).toList();
    }

    private EventSubmission only() throws IOException {
        Assertions.assertEquals(1, this.api.submissions.size());
        return this.api.submissions.remove();
    }

    private static List<Integer> corner(CompoundTag payload, String prefix) {
        return List.of(
            payload.getIntOr(prefix + "_x", Integer.MIN_VALUE),
            payload.getIntOr(prefix + "_y", Integer.MIN_VALUE),
            payload.getIntOr(prefix + "_z", Integer.MIN_VALUE)
        );
    }

    private static Actor player(UUID id) {
        var actor = Mockito.mock(Actor.class);
        Mockito.when(actor.isPlayer()).thenReturn(true);
        Mockito.when(actor.getUniqueId()).thenReturn(id);
        return actor;
    }
}
