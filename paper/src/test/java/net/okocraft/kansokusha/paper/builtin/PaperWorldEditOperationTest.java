package net.okocraft.kansokusha.paper.builtin;

import net.kyori.adventure.key.Key;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Locale;

class PaperWorldEditOperationTest {

    @ParameterizedTest
    @CsvSource({
        "//set stone, EDIT",
        "/replace stone air, EDIT",
        "//PASTE -a, PASTE",
        "/paste, PASTE",
        "//undo 3, UNDO",
        "/worldedit:undo, UNDO",
        "//redo, REDO",
        "//schematic paste, EDIT",
        "//pasteX, EDIT"
    })
    void testClassifiesByCommandName(String command, PaperWorldEditOperation expected) {
        Assertions.assertEquals(expected, PaperWorldEditOperation.of(command));
    }

    @Test
    void testEditsWithoutCommandAreEdits() {
        Assertions.assertEquals(PaperWorldEditOperation.EDIT, PaperWorldEditOperation.of(null));
        Assertions.assertEquals(PaperWorldEditOperation.EDIT, PaperWorldEditOperation.of(""));
    }

    @Test
    void testEventTypesAreInTheWorldEditNamespace() {
        Assertions.assertEquals(5, PaperWorldEditOperation.EVENT_TYPES.size());
        for (var operation : PaperWorldEditOperation.values()) {
            if (operation == PaperWorldEditOperation.FAWE_EDIT) {
                continue;
            }
            Assertions.assertEquals("worldedit", operation.eventType().namespace());
            Assertions.assertEquals(operation.name().toLowerCase(Locale.ROOT), operation.eventType().value());
        }
    }

    @Test
    void testFaweSessionsHaveTheirOwnEventType() {
        Assertions.assertEquals(Key.key("fawe", "edit"), PaperWorldEditOperation.FAWE_EDIT.eventType());
    }
}
