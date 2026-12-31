package net.okocraft.kansokusha.paper.builtin;

import dev.siroshun.mcmsgdef.DefaultMessageDefiner;
import dev.siroshun.mcmsgdef.MessageKey;
import dev.siroshun.mcmsgdef.Placeholder;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.translation.Argument;
import net.minecraft.nbt.CompoundTag;
import net.okocraft.kansokusha.common.command.EventPresentationMessages;
import net.okocraft.kansokusha.common.command.EventPresenter;
import net.okocraft.kansokusha.common.command.EventRenderer;
import net.okocraft.kansokusha.common.search.SearchPage;
import org.jetbrains.annotations.NotNullByDefault;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Presents the {@code worldedit:*} and {@code fawe:edit} edit summary events.
 */
@NotNullByDefault
final class PaperWorldEditEventView {

    private static final DefaultMessageDefiner MESSAGES = DefaultMessageDefiner.create();
    private static final Placeholder<Component> ACTOR = value -> Argument.component("actor", value);
    private static final Placeholder<Integer> BLOCKS = value -> Argument.numeric("blocks", value);
    private static final Placeholder<String> COMMAND = value -> Argument.string("command", value);
    private static final Placeholder<String> MIN = value -> Argument.string("min", value);
    private static final Placeholder<String> MAX = value -> Argument.string("max", value);

    private static final Map<Key, MessageKey.Arg2<Component, Integer>> SUMMARIES = Map.of(
        PaperWorldEditOperation.EDIT.eventType(),
        MESSAGES.define("kansokusha.display.worldedit.edit", "<actor>WorldEdit edit <blocks> blocks")
            .with(ACTOR, BLOCKS),
        PaperWorldEditOperation.PASTE.eventType(),
        MESSAGES.define("kansokusha.display.worldedit.paste", "<actor>WorldEdit paste <blocks> blocks")
            .with(ACTOR, BLOCKS),
        PaperWorldEditOperation.UNDO.eventType(),
        MESSAGES.define("kansokusha.display.worldedit.undo", "<actor>WorldEdit undo <blocks> blocks")
            .with(ACTOR, BLOCKS),
        PaperWorldEditOperation.REDO.eventType(),
        MESSAGES.define("kansokusha.display.worldedit.redo", "<actor>WorldEdit redo <blocks> blocks")
            .with(ACTOR, BLOCKS),
        PaperWorldEditOperation.FAWE_EDIT.eventType(),
        MESSAGES.define("kansokusha.display.fawe.edit", "<actor>FAWE edit <blocks> blocks written")
            .with(ACTOR, BLOCKS)
    );
    private static final MessageKey.Arg1<String> COMMAND_LINE = MESSAGES.define(
        "kansokusha.display.worldedit.command", "Command: <command>").with(COMMAND);
    private static final MessageKey.Arg2<String, String> RANGE = MESSAGES.define(
        "kansokusha.display.worldedit.range", "Range: <min> → <max>").with(MIN, MAX);

    private PaperWorldEditEventView() {
    }

    static Map<String, String> defaultMessages() {
        return MESSAGES.getCollectedMessages();
    }

    static boolean supports(Key eventType) {
        return SUMMARIES.containsKey(eventType);
    }

    static EventPresenter.Content present(SearchPage.Event event, CompoundTag payload, boolean detailed,
                                          EventRenderer renderer) {
        var actor = payload.contains("actor_name") && event.actorName().isEmpty()
            ? Component.text(payload.getStringOr("actor_name", ""))
            : renderer.actor(event);
        var summary = SUMMARIES.get(event.eventType()).apply(
            actor.equals(Component.empty()) ? actor : actor.append(Component.space()),
            payload.getIntOr("blocks", 0)
        );

        var details = new ArrayList<Component>();
        var command = payload.getStringOr("command", "");
        if (!command.isEmpty()) {
            details.add(COMMAND_LINE.apply(command));
        }
        if (payload.contains("min_x")) {
            details.add(RANGE.apply(
                corner(payload, "min"),
                corner(payload, "max")
            ));
        }
        return new EventPresenter.Content(summary, detailed ? details : List.of(), EventRenderer.join(details),
            Map.of("raw", new EventPresenter.Section(EventPresentationMessages.RAW.asComponent(),
                () -> PaperPayloadDisplay.details(payload))));
    }

    private static String corner(CompoundTag payload, String prefix) {
        return payload.getIntOr(prefix + "_x", 0) + " " + payload.getIntOr(prefix + "_y", 0) + " "
            + payload.getIntOr(prefix + "_z", 0);
    }
}
