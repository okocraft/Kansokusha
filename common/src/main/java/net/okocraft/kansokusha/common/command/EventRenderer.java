package net.okocraft.kansokusha.common.command;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.okocraft.kansokusha.api.actor.BlockActor;
import net.okocraft.kansokusha.api.actor.EntityActor;
import net.okocraft.kansokusha.api.actor.PlayerActor;
import net.okocraft.kansokusha.common.search.EventDetail;
import net.okocraft.kansokusha.common.search.SearchPage;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNullByDefault;

import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/** Shared search/inspection/detail composition, independent of storage and platform codecs. */
@ApiStatus.Internal
@NotNullByDefault
public final class EventRenderer {

    public enum NameKind { BLOCK, ITEM, ENTITY, OTHER }

    private final BiFunction<EventLocation, Boolean, Component> locations;
    private final boolean debug;
    private final Optional<String> returnCommand;
    private final Clock clock;
    private final ZoneId timezone;
    private final EventPresenter presenter;
    private final BiFunction<Key, NameKind, Component> names;

    public EventRenderer(Clock clock, ZoneId timezone, EventPresenter presenter,
                         BiFunction<Key, NameKind, Component> names) {
        this(clock, timezone, presenter, names, true, Optional.empty(), EventLocation::plain);
    }

    private EventRenderer(Clock clock, ZoneId timezone, EventPresenter presenter,
                          BiFunction<Key, NameKind, Component> names, boolean debug, Optional<String> returnCommand,
                          BiFunction<EventLocation, Boolean, Component> locations) {
        this.debug = debug;
        this.locations = locations;
        this.returnCommand = returnCommand;
        this.clock = clock;
        this.timezone = timezone;
        this.presenter = presenter;
        this.names = names;
    }

    public EventRenderer withDebug(boolean debug) {
        return new EventRenderer(this.clock, this.timezone, this.presenter, this.names, debug, this.returnCommand, this.locations);
    }

    public EventRenderer withReturnCommand(Optional<String> command) {
        return new EventRenderer(this.clock, this.timezone, this.presenter, this.names, this.debug, command, this.locations);
    }

    public EventRenderer withLocations(BiFunction<EventLocation, Boolean, Component> locations) {
        return new EventRenderer(this.clock, this.timezone, this.presenter, this.names, this.debug, this.returnCommand, locations);
    }

    public Component location(EventLocation location, boolean showWorld) {
        return this.locations.apply(location, showWorld);
    }

    private Component backLink(Component navigation) {
        return this.returnCommand.map(command -> {
            var back = EventPresentationMessages.BACK.asComponent().clickEvent(ClickEvent.runCommand(command));
            return navigation.equals(Component.empty()) ? back : navigation.append(Component.space()).append(back);
        }).orElse(navigation);
    }

    public boolean debug() { return this.debug; }

    public static EventRenderer generic(Clock clock, ZoneId timezone) {
        return new EventRenderer(clock, timezone, (event, detailed, renderer) -> Optional.empty(),
            (key, kind) -> Component.text(key.asString()));
    }

    public Component name(Key key, NameKind kind) {
        var name = this.names.apply(key, kind);
        return this.debug ? name : name.hoverEvent(null);
    }

    public Component actor(SearchPage.Event event) {
        return switch (event.actor().orElse(null)) {
            case null -> Component.empty();
            case PlayerActor player -> !this.debug && event.actorName().isPresent() ? Component.text(event.actorName().get()) : SearchCommandSupport.withUuidHover(
                event.actorName().map(name -> (Component) Component.text(name)).orElse(EventCommandMessages.ACTOR_PLAYER.asComponent()), player.uniqueId());
            case EntityActor entity -> !this.debug ? this.name(entity.entityType(), NameKind.ENTITY) : SearchCommandSupport.withUuidHover(
                this.name(entity.entityType(), NameKind.ENTITY), entity.uniqueId());
            case BlockActor block -> this.name(block.blockType(), NameKind.BLOCK);
        };
    }

    public Component row(SearchPage.Event event, boolean detailsPermitted, boolean location) {
        return this.row(event, detailsPermitted, location, true);
    }

    public Component row(SearchPage.Event event, boolean detailsPermitted, boolean location, boolean world) {
        var content = this.content(event, false);
        var result = summaryRow(event, content);
        if (location && (event.position().isPresent() || event.world().isPresent())) {
            result = result.append(Component.space()).append(location(event, world));
        }
        var context = new ArrayList<Component>();
        if (event.position().isPresent() || event.world().isPresent() || event.server().isPresent()) {
            context.add(EventFieldMessages.field("location", location(event, true)));
        }
        if (!content.hover().equals(Component.empty())) {
            context.add(content.hover());
        }
        if (detailsPermitted) {
            context.add(EventPresentationMessages.HINT.asComponent());
        }
        var hover = join(context);
        result = result.hoverEvent(HoverEvent.showText(hover));
        return detailsPermitted ? result.clickEvent(ClickEvent.runCommand(command(event.eventId(), "", 1))) : result;
    }

    public List<Component> detail(EventDetail detail) {
        return this.view(detail, "", 1);
    }

    public List<Component> view(EventDetail detail, String view, int page) {
        var event = detail.event();
        if (!this.debug && (view.equals("record") || view.equals("raw"))) {
            return List.of(EventCommandMessages.PERMISSION_DENIED.asComponent());
        }
        var content = this.content(event, true);
        if (!view.isEmpty()) {
            Supplier<List<Component>> lines = view.equals("record") ? () -> {
                var all = new ArrayList<>(EventCommandSupport.commonFields(detail, this));
                var raw = content.sections().get("raw");
                if (raw != null) {
                    all.addAll(raw.lines().get());
                } else {
                    all.addAll(content.details());
                }
                return all;
            } : content.sections().containsKey(view) ? content.sections().get(view).lines() : null;
            return lines == null ? invalid(EventPresentationMessages.INVALID_VIEW.asComponent(), event.eventId())
                : section(event.eventId(), view, page, lines.get());
        }
        var result = new ArrayList<Component>();
        result.add(EventPresentationMessages.HEADER.apply(absolute(event.occurredAt())));
        result.add(summaryRow(event, content));
        result.addAll(content.details());
        if (event.world().isPresent() || event.server().isPresent() || event.position().isPresent()) {
            result.add(EventCommandMessages.DETAIL_LINE.apply(EventPresentationMessages.LOCATION.asComponent(), location(event, true)));
        }
        // Fixed order: content views, then the record information, then the navigation links.
        var buttons = new ArrayList<Component>();
        for (var entry : content.sections().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            if (!entry.getKey().equals("raw")) {
                buttons.add(entry.getValue().label()
                    .clickEvent(ClickEvent.runCommand(command(event.eventId(), entry.getKey(), 1))));
            }
        }
        if (this.debug) {
            buttons.add(EventPresentationMessages.RECORD.asComponent()
                .hoverEvent(HoverEvent.showText(join(EventCommandSupport.metadata(detail, this))))
                .clickEvent(ClickEvent.runCommand(command(event.eventId(), "record", 1))));
        }
        Component actions = Component.join(JoinConfiguration.spaces(), buttons);
        var navigation = backLink(actions);
        if (!navigation.equals(Component.empty())) result.add(navigation);
        return List.copyOf(result);
    }

    private List<Component> section(UUID id, String view, int page, List<Component> lines) {
        var pages = Math.max(1, (lines.size() + 7) / 8);
        if (page < 1 || page > pages) {
            return invalid(EventPresentationMessages.INVALID_PAGE.asComponent(), id);
        }
        var result = new ArrayList<Component>(lines.subList(Math.min((page - 1) * 8, lines.size()), Math.min(page * 8, lines.size())));
        var navigation = overviewLink(id).append(Component.space())
            .append(EventPresentationMessages.PAGE.apply(page, pages));
        if (page > 1) {
            navigation = navigation.append(Component.space()).append(SearchCommandMessages.PREVIOUS.asComponent()
                .clickEvent(ClickEvent.runCommand(command(id, view, page - 1))));
        }
        if (page < pages) {
            navigation = navigation.append(Component.space()).append(SearchCommandMessages.NEXT.asComponent()
                .clickEvent(ClickEvent.runCommand(command(id, view, page + 1))));
        }
        result.add(backLink(navigation));
        return List.copyOf(result);
    }

    private Component summaryRow(SearchPage.Event event, EventPresenter.Content content) {
        return EventPresentationMessages.ROW.apply(
            EventTime.relative(event.occurredAt(), this.clock.instant(), this.timezone), content.summary())
            .colorIfAbsent(NamedTextColor.GRAY);
    }

    private static Component overviewLink(UUID id) {
        return EventPresentationMessages.OVERVIEW.asComponent().clickEvent(ClickEvent.runCommand(command(id, "", 1)));
    }

    private static List<Component> invalid(Component message, UUID id) {
        return List.of(message.append(Component.space()).append(overviewLink(id)));
    }

    public static Component join(List<Component> lines) {
        var result = Component.empty();
        for (var line : lines) {
            if (!result.equals(Component.empty())) {
                result = result.append(Component.newline());
            }
            result = result.append(line);
        }
        return result;
    }

    public static String command(UUID id, String view, int page) {
        return "/kansokusha event " + id + (view.isEmpty() ? "" : " " + view + " " + page);
    }

    Component absolute(java.time.Instant instant) {
        return EventTime.absolute(instant, this.timezone);
    }

    private EventPresenter.Content content(SearchPage.Event event, boolean detailed) {
        try {
            var content = this.presenter.present(event, detailed, this);
            if (content.isPresent()) {
                return content.get();
            }
        } catch (RuntimeException ignored) {
            // A corrupt/unsupported provider payload must not hide the rest of the page.
        }
        var summary = this.actor(event).append(Component.space())
            .append(this.debug ? Component.text(SearchCommandSupport.displayEventType(event.eventType()))
                : EventPresentationMessages.UNKNOWN_EVENT.asComponent());
        if (this.debug && event.targetType().isPresent()) {
            summary = summary.append(Component.space()).append(this.name(event.targetType().get(), NameKind.OTHER));
        }
        if (event.searchText().isPresent()) {
            summary = summary.append(Component.space()).append(Component.text(preview(event.searchText().get())));
        }
        var sections = event.searchText().map(text -> Map.of("text", new EventPresenter.Section(
            EventPresentationMessages.FULL.asComponent(), () -> textLines(text)))).orElse(Map.of());
        return new EventPresenter.Content(summary, List.of(), (this.debug ? EventPresentationMessages.UNAVAILABLE : EventPresentationMessages.UNAVAILABLE_USER).asComponent(), sections);
    }

    public static List<Component> textLines(String text) {
        var lines = new ArrayList<Component>();
        for (var paragraph : text.split("\\R", -1)) {
            if (paragraph.isEmpty()) {
                lines.add(Component.empty());
            }
            for (var offset = 0; offset < paragraph.length();) {
                var end = paragraph.offsetByCodePoints(offset, Math.min(64, paragraph.codePointCount(offset, paragraph.length())));
                lines.add(Component.text(paragraph.substring(offset, end)));
                offset = end;
            }
        }
        return List.copyOf(lines);
    }

    public static String preview(String text) {
        var line = text.replace('\r', ' ').replace('\n', ' ');
        var count = line.codePointCount(0, line.length());
        return count <= 36 ? line : line.substring(0, line.offsetByCodePoints(0, 36)) + "…";
    }

    private Component location(SearchPage.Event event, boolean world) {
        return this.location(EventLocation.of(event), world);
    }
}
