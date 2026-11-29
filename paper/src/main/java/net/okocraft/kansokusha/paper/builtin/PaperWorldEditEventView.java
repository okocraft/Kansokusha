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
import java.util.Map;

/**
 * Presents the {@code worldedit:*} edit summary events.
 */
@NotNullByDefault
final class PaperWorldEditEventView {

    static final String NAMESPACE = "worldedit";

    private static final DefaultMessageDefiner MESSAGES = DefaultMessageDefiner.create();
    private static final Placeholder<Component> ACTOR = value -> Argument.component("actor", value);
    private static final Placeholder<Integer> BLOCKS = value -> Argument.numeric("blocks", value);
    private static final Placeholder<String> COMMAND = value -> Argument.string("command", value);
    private static final Placeholder<String> MIN = value -> Argument.string("min", value);
    private static final Placeholder<String> MAX = value -> Argument.string("max", value);
    private static final Placeholder<String> IMPLEMENTATION = value -> Argument.string("implementation", value);

    private static final Map<String, MessageKey.Arg2<Component, Integer>> SUMMARIES = Map.of(
        "edit", MESSAGES.define("kansokusha.display.worldedit.edit", "<actor>WorldEdit edit <blocks> blocks")
            .with(ACTOR, BLOCKS),
        "paste", MESSAGES.define("kansokusha.display.worldedit.paste", "<actor>WorldEdit paste <blocks> blocks")
            .with(ACTOR, BLOCKS),
        "undo", MESSAGES.define("kansokusha.display.worldedit.undo", "<actor>WorldEdit undo <blocks> blocks")
            .with(ACTOR, BLOCKS),
        "redo", MESSAGES.define("kansokusha.display.worldedit.redo", "<actor>WorldEdit redo <blocks> blocks")
            .with(ACTOR, BLOCKS)
    );
    // Used when the edit reported no block count, as FastAsyncWorldEdit sessions do.
    private static final Map<String, MessageKey.Arg1<Component>> UNSIZED_SUMMARIES = Map.of(
        "edit", MESSAGES.define("kansokusha.display.worldedit.edit-unsized", "<actor>WorldEdit edit").with(ACTOR),
        "paste", MESSAGES.define("kansokusha.display.worldedit.paste-unsized", "<actor>WorldEdit paste").with(ACTOR),
        "undo", MESSAGES.define("kansokusha.display.worldedit.undo-unsized", "<actor>WorldEdit undo").with(ACTOR),
        "redo", MESSAGES.define("kansokusha.display.worldedit.redo-unsized", "<actor>WorldEdit redo").with(ACTOR)
    );
    private static final MessageKey.Arg1<String> COMMAND_LINE = MESSAGES.define(
        "kansokusha.display.worldedit.command", "Command: <command>").with(COMMAND);
    private static final MessageKey.Arg2<String, String> RANGE = MESSAGES.define(
        "kansokusha.display.worldedit.range", "Range: <min> → <max>").with(MIN, MAX);
    private static final MessageKey.Arg1<String> SOURCE = MESSAGES.define(
        "kansokusha.display.worldedit.implementation", "Plugin: <implementation>").with(IMPLEMENTATION);

    private PaperWorldEditEventView() {
    }

    static Map<String, String> defaultMessages() {
        return MESSAGES.getCollectedMessages();
    }

    static boolean supports(Key eventType) {
        return eventType.namespace().equals(NAMESPACE) && SUMMARIES.containsKey(eventType.value());
    }

    static EventPresenter.Content present(SearchPage.Event event, CompoundTag payload, boolean detailed,
                                          EventRenderer renderer) {
        var actor = payload.contains("actor_name") && event.actorName().isEmpty()
            ? Component.text(payload.getStringOr("actor_name", ""))
            : renderer.actor(event);
        var spacedActor = actor.equals(Component.empty()) ? actor : actor.append(Component.space());
        var operation = event.eventType().value();
        var summary = payload.contains("blocks")
            ? SUMMARIES.get(operation).apply(spacedActor, payload.getIntOr("blocks", 0))
            : UNSIZED_SUMMARIES.get(operation).apply(spacedActor);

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
        var implementation = payload.getStringOr("implementation", "");
        if (!implementation.isEmpty()) {
            details.add(SOURCE.apply(implementation));
        }
        return new EventPresenter.Content(summary, detailed ? details : java.util.List.of(), EventRenderer.join(details),
            Map.of("raw", new EventPresenter.Section(EventPresentationMessages.RAW.asComponent(),
                () -> PaperPayloadDisplay.details(payload))));
    }

    private static String corner(CompoundTag payload, String prefix) {
        return payload.getIntOr(prefix + "_x", 0) + " " + payload.getIntOr(prefix + "_y", 0) + " "
            + payload.getIntOr(prefix + "_z", 0);
    }
}
