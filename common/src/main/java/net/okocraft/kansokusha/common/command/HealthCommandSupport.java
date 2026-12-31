package net.okocraft.kansokusha.common.command;

import dev.siroshun.mcmsgdef.MessageKey;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.okocraft.kansokusha.common.search.DatabaseHealth;
import net.okocraft.kansokusha.common.search.EventSearchBackend;
import net.okocraft.kansokusha.common.search.EventTypeStatistics;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Implements {@code /kansokusha admin health}, which shows the state of the event database and where its
 * size comes from.
 */
@NotNullByDefault
public final class HealthCommandSupport {

    public static final String PERMISSION = "kansokusha.command.admin.health";

    private static final String[] BINARY_UNITS = {"KiB", "MiB", "GiB", "TiB"};

    public static void execute(EventSearchBackend backend, Consumer<Component> sendMessage) {
        backend.health().whenComplete((health, failure) -> {
            if (failure != null) {
                sendMessage.accept(HealthCommandMessages.FAILED.asComponent());
                return;
            }
            render(health).forEach(sendMessage);
        });
    }

    public static void executeStored(EventSearchBackend backend, Consumer<Component> sendMessage) {
        backend.storedEventStatistics().whenComplete((statistics, failure) -> {
            if (failure != null) {
                sendMessage.accept(HealthCommandMessages.FAILED.asComponent());
                return;
            }
            renderStored(statistics).forEach(sendMessage);
        });
    }

    /**
     * @param eventType the event type to count as {@code namespace:value}, or {@code null} for all types
     */
    public static void executeDaily(EventSearchBackend backend, @Nullable String eventType, Consumer<Component> sendMessage) {
        Key key = null;
        if (eventType != null) {
            if (eventType.indexOf(':') < 0 || !Key.parseable(eventType)) {
                sendMessage.accept(HealthCommandMessages.INVALID_EVENT_TYPE.asComponent());
                return;
            }
            key = Key.key(eventType);
        }
        var typeLabel = key == null
            ? HealthCommandMessages.DAILY_ALL_TYPES.asComponent()
            : Component.text(key.asString());
        backend.storedDailyStatistics(key).whenComplete((days, failure) -> {
            if (failure != null) {
                sendMessage.accept(HealthCommandMessages.FAILED.asComponent());
                return;
            }
            sendMessage.accept(HealthCommandMessages.DAILY_HEADER.apply(typeLabel));
            days.forEach(day -> sendMessage.accept(HealthCommandMessages.DAILY_LINE.apply(
                Component.text(day.day().toString()),
                Component.text(String.format(Locale.ROOT, "%,d", day.count())),
                Component.text(formatBytes(day.bytes()))
            )));
        });
    }

    static List<Component> renderStored(Map<Key, EventTypeStatistics> statistics) {
        var total = statistics.values().stream().mapToLong(EventTypeStatistics::count).sum();
        var lines = new ArrayList<Component>();
        lines.add(HealthCommandMessages.STORED_HEADER.asComponent());
        statistics.entrySet().stream()
            .sorted(Map.Entry.<Key, EventTypeStatistics>comparingByValue(
                Comparator.comparingLong(EventTypeStatistics::bytes).reversed()
            ).thenComparing(entry -> entry.getKey().asString()))
            .forEach(entry -> {
                var value = entry.getValue();
                lines.add(HealthCommandMessages.STORED_LINE.apply(
                    Component.text(entry.getKey().asString()),
                    Component.text(String.format(Locale.ROOT, "%,d", value.count())),
                    Component.text(formatShare(value.count(), total) + ", " + formatBytes(value.bytes())),
                    Component.text(String.format(Locale.ROOT, "%,d", value.recent())),
                    Component.text(formatInstant(value.latest()))
                ));
            });
        return lines;
    }

    static String formatShare(long count, long total) {
        return total <= 0 ? "-" : String.format(Locale.ROOT, "%.1f%%", count * 100.0 / total);
    }

    static List<Component> render(DatabaseHealth health) {
        var stored = health.stored();
        var queue = health.queue();
        return List.of(
            HealthCommandMessages.HEADER.asComponent(),
            line(HealthCommandMessages.EVENTS, Component.text(stored.events())),
            line(HealthCommandMessages.PLAYER_NAMES, Component.text(stored.playerNames())),
            line(HealthCommandMessages.OLDEST_EVENT, Component.text(formatInstant(stored.oldestEvent()))),
            line(HealthCommandMessages.NEWEST_EVENT, Component.text(formatInstant(stored.newestEvent()))),
            line(HealthCommandMessages.DATABASE_SIZE, Component.text(formatBytes(stored.databaseBytes()))),
            line(HealthCommandMessages.USED_SPACE, Component.text(formatBytes(stored.usedBytes()))),
            line(HealthCommandMessages.FREE_SPACE, Component.text(formatBytes(stored.freeBytes()))),
            line(HealthCommandMessages.WAL_SIZE, Component.text(formatBytes(stored.walBytes()))),
            line(HealthCommandMessages.QUEUE, Component.text(queue.queued() + " / " + queue.capacity())),
            line(HealthCommandMessages.LOST, warning(queue.lost())),
            line(HealthCommandMessages.REJECTED, warning(queue.rejected()))
        );
    }

    private static Component line(MessageKey label, Component value) {
        return HealthCommandMessages.LINE.apply(label.asComponent(), value);
    }

    private static Component warning(long count) {
        return Component.text(count, count > 0 ? NamedTextColor.RED : NamedTextColor.AQUA);
    }

    static String formatInstant(Optional<Instant> instant) {
        return instant.map(Instant::toString).orElse("-");
    }

    static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        var value = (double) bytes;
        var unit = -1;
        while (value >= 1024 && unit < BINARY_UNITS.length - 1) {
            value /= 1024;
            unit++;
        }
        return String.format(Locale.ROOT, "%.1f %s", value, BINARY_UNITS[unit]);
    }

    private HealthCommandSupport() {
        throw new UnsupportedOperationException();
    }
}
