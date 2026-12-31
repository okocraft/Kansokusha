package net.okocraft.kansokusha.common.command;

import dev.siroshun.mcmsgdef.DefaultMessageDefiner;
import dev.siroshun.mcmsgdef.MessageKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.translation.Argument;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.UnmodifiableView;

import java.util.Map;

@NotNullByDefault
public final class HealthCommandMessages {

    private static final DefaultMessageDefiner DEFINER = DefaultMessageDefiner.create();

    public static final MessageKey HEADER = DEFINER
        .define("kansokusha.command.health.header", "<gold>Kansokusha database health</gold>");

    public static final MessageKey FAILED = DEFINER
        .define(
            "kansokusha.command.health.failed",
            "<red>Failed to read the database health. Check the server log.</red>"
        );

    public static final MessageKey.Arg2<Component, Component> LINE = DEFINER
        .define(
            "kansokusha.command.health.line",
            "<gray><label><dark_gray>: </dark_gray><aqua><value></aqua></gray>"
        )
        .with(label -> Argument.component("label", label), value -> Argument.component("value", value));

    public static final MessageKey EVENTS = DEFINER
        .define("kansokusha.command.health.label.events", "Stored events");

    public static final MessageKey PLAYER_NAMES = DEFINER
        .define("kansokusha.command.health.label.player-names", "Stored player names");

    public static final MessageKey OLDEST_EVENT = DEFINER
        .define("kansokusha.command.health.label.oldest-event", "Oldest event");

    public static final MessageKey NEWEST_EVENT = DEFINER
        .define("kansokusha.command.health.label.newest-event", "Newest event");

    public static final MessageKey DATABASE_SIZE = DEFINER
        .define("kansokusha.command.health.label.database-size", "Database file size");

    public static final MessageKey USED_SPACE = DEFINER
        .define("kansokusha.command.health.label.used-space", "Used space in database file");

    public static final MessageKey FREE_SPACE = DEFINER
        .define("kansokusha.command.health.label.free-space", "Reusable space in database file");

    public static final MessageKey WAL_SIZE = DEFINER
        .define("kansokusha.command.health.label.wal-size", "Write-ahead log size");

    public static final MessageKey QUEUE = DEFINER
        .define("kansokusha.command.health.label.queue", "Write queue");

    public static final MessageKey LOST = DEFINER
        .define("kansokusha.command.health.label.lost", "Events lost to write failures");

    public static final MessageKey REJECTED = DEFINER
        .define("kansokusha.command.health.label.rejected", "Events rejected by a full queue");

    public static final MessageKey STORED_HEADER = DEFINER
        .define("kansokusha.command.health.stored.header", "<gold>Stored events by type</gold>");

    public static final MessageKey.Arg5<Component, Component, Component, Component, Component> STORED_LINE = DEFINER
        .define(
            "kansokusha.command.health.stored.line",
            "<gray><type><dark_gray>: </dark_gray><aqua><count></aqua> <dark_gray>(<share>)</dark_gray>"
                + "<dark_gray> / last 24h </dark_gray><aqua><recent></aqua>"
                + "<dark_gray> / latest </dark_gray><aqua><latest></aqua></gray>"
        )
        .with(
            type -> Argument.component("type", type),
            count -> Argument.component("count", count),
            share -> Argument.component("share", share),
            recent -> Argument.component("recent", recent),
            latest -> Argument.component("latest", latest)
        );

    public static final MessageKey.Arg1<Component> DAILY_HEADER = DEFINER
        .define("kansokusha.command.health.daily.header", "<gold>Stored events by day (UTC): <type></gold>")
        .with(type -> Argument.component("type", type));

    public static final MessageKey DAILY_ALL_TYPES = DEFINER
        .define("kansokusha.command.health.daily.all-types", "all event types");

    public static final MessageKey.Arg3<Component, Component, Component> DAILY_LINE = DEFINER
        .define(
            "kansokusha.command.health.daily.line",
            "<gray><day><dark_gray>: </dark_gray><aqua><count></aqua><dark_gray> / </dark_gray><aqua><size></aqua></gray>"
        )
        .with(
            day -> Argument.component("day", day),
            count -> Argument.component("count", count),
            size -> Argument.component("size", size)
        );

    public static final MessageKey INVALID_EVENT_TYPE = DEFINER
        .define(
            "kansokusha.command.health.daily.invalid-type",
            "<red>Specify an event type like kansokusha:fluid_change.</red>"
        );

    public static @UnmodifiableView Map<String, String> defaultMessages() {
        return DEFINER.getCollectedMessages();
    }

    private HealthCommandMessages() {
        throw new UnsupportedOperationException();
    }
}
