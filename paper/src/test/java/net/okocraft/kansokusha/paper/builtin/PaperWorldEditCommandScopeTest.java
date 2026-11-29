package net.okocraft.kansokusha.paper.builtin;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

class PaperWorldEditCommandScopeTest {

    private static final UUID ALICE = UUID.fromString("123e4567-e89b-12d3-a456-426614174001");
    private static final UUID BOB = UUID.fromString("123e4567-e89b-12d3-a456-426614174002");

    @Test
    void testCommandIsVisibleOnlyInsideTheScopeOfItsPlayer() {
        var scope = new PaperWorldEditCommandScope();
        Assertions.assertNull(scope.commandOf(ALICE));

        scope.enter(ALICE, "//paste");
        Assertions.assertEquals("//paste", scope.commandOf(ALICE));
        Assertions.assertNull(scope.commandOf(BOB));
        Assertions.assertNull(scope.commandOf(null));

        scope.exit();
        Assertions.assertNull(scope.commandOf(ALICE));
    }

    @Test
    void testCommandIsNotVisibleOnAnotherThread() throws Exception {
        var scope = new PaperWorldEditCommandScope();
        scope.enter(ALICE, "//set stone");
        var seen = new AtomicReference<String>("unset");

        var thread = new Thread(() -> seen.set(scope.commandOf(ALICE)));
        thread.start();
        thread.join();

        Assertions.assertNull(seen.get());
        Assertions.assertEquals("//set stone", scope.commandOf(ALICE));
        scope.exit();
    }

    @Test
    void testEnteringAgainReplacesTheCommand() {
        var scope = new PaperWorldEditCommandScope();
        scope.enter(ALICE, "//set stone");
        scope.enter(ALICE, "//undo");
        Assertions.assertEquals("//undo", scope.commandOf(ALICE));
        scope.exit();
    }
}
