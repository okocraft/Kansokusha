package net.okocraft.kansokusha.common.storage.duckdb;

import net.kyori.adventure.key.Key;
import net.okocraft.kansokusha.api.actor.BlockActor;
import net.okocraft.kansokusha.api.actor.EntityActor;
import net.okocraft.kansokusha.api.actor.EventActor;
import net.okocraft.kansokusha.api.actor.PlayerActor;
import net.okocraft.kansokusha.api.event.EventPayload;
import net.okocraft.kansokusha.api.event.EventSubmission;
import net.okocraft.kansokusha.api.event.PayloadGeneration;
import net.okocraft.kansokusha.api.position.BlockPosition;
import net.okocraft.kansokusha.common.search.DailyStatistics;
import net.okocraft.kansokusha.common.search.SearchPage;
import net.okocraft.kansokusha.common.search.SearchRequest;
import net.okocraft.kansokusha.common.search.query.SearchQuery;
import net.okocraft.kansokusha.common.search.query.SearchQueryParser;
import net.okocraft.kansokusha.common.storage.QueuedEvent;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

class DuckDbEventSearchTest {

    private static final Instant NOW = Instant.parse("2026-09-27T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW.plus(Duration.ofDays(1)), ZoneOffset.UTC);
    private static final Key AUDIT = Key.key("example", "audit");
    private static final Key OTHER = Key.key("example", "other");
    private static final Key LOGIN = Key.key("example", "login");
    private static final Key SERVER = Key.key("example", "server");
    private static final Key OVERWORLD = Key.key("minecraft", "overworld");
    private static final Key NETHER = Key.key("minecraft", "the_nether");
    private static final Key STONE = Key.key("minecraft", "stone");
    private static final Key DIRT = Key.key("minecraft", "dirt");
    private static final UUID PLAYER_ONE =
        UUID.fromString("123e4567-e89b-12d3-a456-426614174201");
    private static final UUID PLAYER_TWO =
        UUID.fromString("123e4567-e89b-12d3-a456-426614174202");
    private static final UUID ENTITY =
        UUID.fromString("123e4567-e89b-12d3-a456-426614174203");

    @Test
    void testSearchRequestEnforcesBackendPageSizeLimit() {
        var atMaximum = request(
            "limit " + SearchRequest.MAX_LIMIT,
            Set.of(AUDIT),
            Optional.empty(),
            Optional.empty(),
            20
        );
        Assertions.assertEquals(SearchRequest.MAX_LIMIT, atMaximum.limit());

        Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> request(
                "limit " + (SearchRequest.MAX_LIMIT + 1),
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            )
        );
        Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> request(
                "limit 2147483647",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            )
        );
        Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> request(
                "",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                SearchRequest.MAX_LIMIT + 1
            )
        );
    }

    @Test
    void testHealthReportsStoredEvents(@TempDir Path dir) throws Exception {
        try (var storage = DuckDbStorageImpl.open(dir.resolve("kansokusha.duckdb"))) {
            var empty = storage.health();
            Assertions.assertEquals(0, empty.events());
            Assertions.assertEquals(0, empty.playerNames());
            Assertions.assertTrue(empty.oldestEvent().isEmpty());
            Assertions.assertTrue(empty.newestEvent().isEmpty());

            storage.append(List.of(
                queued(event(AUDIT, NOW, OVERWORLD, new BlockPosition(10, 64, 20), new PlayerActor(PLAYER_ONE), STONE), null),
                queuedLogin(PLAYER_ONE, "Alice", NOW.plusSeconds(5))
            ));

            var health = storage.health();
            Assertions.assertEquals(2, health.events());
            Assertions.assertEquals(1, health.playerNames());
            Assertions.assertEquals(Optional.of(NOW), health.oldestEvent());
            Assertions.assertEquals(Optional.of(NOW.plusSeconds(5)), health.newestEvent());
            Assertions.assertTrue(health.databaseBytes() > 0);
            Assertions.assertTrue(health.walBytes() >= 0);
            Assertions.assertTrue(health.usedBytes() >= 0);
            Assertions.assertTrue(health.freeBytes() >= 0);
        }
    }

    @Test
    void testEventStatisticsByTypeReadCommittedEvents(@TempDir Path dir) throws Exception {
        try (var storage = DuckDbStorageImpl.open(dir.resolve("kansokusha.duckdb"))) {
            Assertions.assertTrue(storage.eventStatisticsByType(NOW).isEmpty());

            storage.append(List.of(
                queued(event(AUDIT, NOW.minusSeconds(60), OVERWORLD, new BlockPosition(10, 64, 20), new PlayerActor(PLAYER_ONE), STONE), null),
                queued(event(AUDIT, NOW, OVERWORLD, new BlockPosition(11, 64, 20), new PlayerActor(PLAYER_ONE), STONE), "abcd")
            ));

            var statistics = storage.eventStatisticsByType(NOW);
            Assertions.assertEquals(java.util.Set.of(AUDIT), statistics.keySet());
            var audit = statistics.get(AUDIT);
            Assertions.assertEquals(2, audit.count());
            Assertions.assertEquals(1, audit.recent());
            Assertions.assertEquals(Optional.of(NOW), audit.latest());
            // The payloads and the 4-byte search text are counted.
            Assertions.assertTrue(audit.bytes() >= 4 + 2);
        }
    }

    @Test
    void testDailyStatisticsGroupByUtcDay(@TempDir Path dir) throws Exception {
        try (var storage = DuckDbStorageImpl.open(dir.resolve("kansokusha.duckdb"))) {
            var yesterday = NOW.minus(Duration.ofDays(1));
            storage.append(List.of(
                queued(event(AUDIT, yesterday, OVERWORLD, new BlockPosition(10, 64, 20), new PlayerActor(PLAYER_ONE), STONE), null),
                queued(event(AUDIT, NOW, OVERWORLD, new BlockPosition(11, 64, 20), new PlayerActor(PLAYER_ONE), STONE), null),
                queued(event(AUDIT, NOW.plusSeconds(1), OVERWORLD, new BlockPosition(12, 64, 20), new PlayerActor(PLAYER_ONE), STONE), null),
                queued(event(OTHER, NOW, OVERWORLD, new BlockPosition(13, 64, 20), new PlayerActor(PLAYER_ONE), STONE), null)
            ));
            var today = NOW.atZone(java.time.ZoneOffset.UTC).toLocalDate();

            var all = storage.dailyStatistics(null);
            Assertions.assertEquals(List.of(today.minusDays(1), today), all.stream().map(DailyStatistics::day).toList());
            Assertions.assertEquals(List.of(1L, 3L), all.stream().map(DailyStatistics::count).toList());
            Assertions.assertTrue(all.stream().allMatch(day -> day.bytes() > 0));

            Assertions.assertEquals(List.of(1L, 2L), storage.dailyStatistics(AUDIT).stream().map(DailyStatistics::count).toList());
        }
    }

    @Test
    void testHistoricalSearchMetadataUsesPersistedDistinctValues(@TempDir Path dir) throws Exception {
        try (var storage = DuckDbStorageImpl.open(dir.resolve("kansokusha.duckdb"))) {
            storage.append(List.of(
                queued(event(
                    AUDIT,
                    NOW,
                    OVERWORLD,
                    new BlockPosition(10, 64, 20),
                    new PlayerActor(PLAYER_ONE),
                    STONE
                ), null),
                queued(event(
                    OTHER,
                    NOW.plusSeconds(1),
                    NETHER,
                    new BlockPosition(1, 70, 2),
                    new EntityActor(ENTITY, Key.key("minecraft", "creeper")),
                    DIRT
                ), null)
            ));

            var metadata = storage.searchMetadata();
            Assertions.assertEquals(Set.of(AUDIT, OTHER), metadata.eventTypes());

            var audit = metadata.retainEventTypes(Set.of(AUDIT));
            Assertions.assertEquals(Set.of(OVERWORLD), audit.worlds());
            Assertions.assertTrue(audit.actorTypes().isEmpty());
            Assertions.assertEquals(Set.of(STONE), audit.targetTypes());

            var other = metadata.retainEventTypes(Set.of(OTHER));
            Assertions.assertEquals(Set.of(NETHER), other.worlds());
            Assertions.assertEquals(
                Set.of(Key.key("minecraft", "creeper")),
                other.actorTypes()
            );
            Assertions.assertEquals(Set.of(DIRT), other.targetTypes());

            Assertions.assertEquals(Set.of(OVERWORLD, NETHER), metadata.worlds());
            Assertions.assertEquals(Set.of(STONE, DIRT), metadata.targetTypes());
        }
    }

    @Test
    void testTypedConditionsProjectionAndPermissionScope(@TempDir Path dir) throws Exception {
        try (var storage = DuckDbStorageImpl.open(dir.resolve("kansokusha.duckdb"))) {
            storage.append(List.of(
                queued(
                    event(
                        AUDIT,
                        NOW,
                        OVERWORLD,
                        new BlockPosition(10, 64, 20),
                        new PlayerActor(PLAYER_ONE),
                        STONE
                    ),
                    "Hello BAN%_* world"
                ),
                queued(
                    event(
                        OTHER,
                        NOW.plusSeconds(1),
                        OVERWORLD,
                        new BlockPosition(12, 200, 18),
                        new EntityActor(ENTITY, Key.key("minecraft", "creeper")),
                        DIRT
                    ),
                    "other text"
                ),
                queued(
                    event(
                        AUDIT,
                        NOW.plusSeconds(2),
                        NETHER,
                        new BlockPosition(10, 80, 20),
                        new BlockActor(Key.key("minecraft", "piston")),
                        STONE
                    ),
                    null
                )
            ));

            var page = storage.search(request(
                "action example:audit target minecraft:stone filter \"ban%_*\"",
                Set.of(AUDIT, OTHER),
                Optional.empty(),
                Optional.empty(),
                20
            ));

            Assertions.assertEquals(1, page.events().size());
            var result = page.events().getFirst();
            Assertions.assertEquals(AUDIT, result.eventType());
            Assertions.assertEquals(NOW, result.occurredAt());
            Assertions.assertEquals(Optional.of(SERVER), result.server());
            Assertions.assertEquals(Optional.of(OVERWORLD), result.world());
            Assertions.assertEquals(Optional.of(new BlockPosition(10, 64, 20)), result.position());
            Assertions.assertEquals(Optional.of(new PlayerActor(PLAYER_ONE)), result.actor());
            Assertions.assertEquals(Optional.of(STONE), result.targetType());
            Assertions.assertEquals(Optional.of("Hello BAN%_* world"), result.searchText());

            Assertions.assertTrue(storage.search(request(
                "action example:audit",
                Set.of(OTHER),
                Optional.empty(),
                Optional.empty(),
                20
            )).events().isEmpty());
        }
    }

    @Test
    void testUserUsesNewestHistoricalUuidWhileActorUuidIsDirect(@TempDir Path dir) throws Exception {
        try (var storage = DuckDbStorageImpl.open(dir.resolve("kansokusha.duckdb"))) {
            storage.append(List.of(queuedLogin(PLAYER_ONE, "SharedName", NOW)));
            storage.append(List.of(queued(
                event(AUDIT, NOW.plusSeconds(1), null, null, new PlayerActor(PLAYER_ONE), null),
                null
            )));
            storage.append(List.of(queuedLogin(PLAYER_TWO, "SharedName", NOW.plusSeconds(2))));
            storage.append(List.of(queued(
                event(AUDIT, NOW.plusSeconds(3), null, null, new PlayerActor(PLAYER_TWO), null),
                null
            )));

            var shared = storage.search(request(
                "user sharedname action example:audit",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            ));
            Assertions.assertEquals(1, shared.events().size());
            Assertions.assertEquals(PLAYER_TWO, actorUuid(shared.events().getFirst()));
            Assertions.assertEquals(Optional.of("SharedName"), shared.events().getFirst().actorName());

            storage.append(List.of(queuedLogin(
                PLAYER_ONE,
                "SharedName",
                NOW.plusSeconds(4)
            )));
            storage.append(List.of(queued(
                event(AUDIT, NOW.plusSeconds(5), null, null, new PlayerActor(PLAYER_ONE), null),
                null
            )));

            var reassigned = storage.search(request(
                "user SHAREDNAME action example:audit",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            ));
            Assertions.assertEquals(2, reassigned.events().size());
            Assertions.assertTrue(reassigned.events().stream().allMatch(
                result -> actorUuid(result).equals(PLAYER_ONE)
            ));

            var direct = storage.search(request(
                "actor-uuid " + PLAYER_TWO + " action example:audit",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            ));
            Assertions.assertEquals(1, direct.events().size());
            Assertions.assertEquals(PLAYER_TWO, actorUuid(direct.events().getFirst()));
        }
    }

    @Test
    void testRadiusAndAroundUseInclusiveXZSquareWithoutYBound(@TempDir Path dir) throws Exception {
        try (var storage = DuckDbStorageImpl.open(dir.resolve("kansokusha.duckdb"))) {
            storage.append(List.of(
                queued(event(
                    AUDIT,
                    NOW,
                    OVERWORLD,
                    new BlockPosition(12, 300, 18),
                    new PlayerActor(PLAYER_ONE),
                    null
                ), null),
                queued(event(
                    AUDIT,
                    NOW.plusSeconds(1),
                    OVERWORLD,
                    new BlockPosition(13, -100, 18),
                    new PlayerActor(PLAYER_ONE),
                    null
                ), null),
                queued(event(
                    AUDIT,
                    NOW.plusSeconds(2),
                    NETHER,
                    new BlockPosition(10, 64, 20),
                    new PlayerActor(PLAYER_ONE),
                    null
                ), null)
            ));

            var center = new SearchQuery.Position(OVERWORLD, 10, 64, 20);
            var radius = storage.search(request(
                "radius 2",
                Set.of(AUDIT),
                Optional.of(center),
                Optional.empty(),
                20
            ));
            Assertions.assertEquals(1, radius.events().size());
            Assertions.assertEquals(300, radius.events().getFirst().position().orElseThrow().y());

            var around = storage.search(request(
                "around minecraft:overworld 10 20 2",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            ));
            Assertions.assertEquals(
                radius.events().stream().map(SearchPage.Event::eventId).toList(),
                around.events().stream().map(SearchPage.Event::eventId).toList()
            );

            Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> request(
                    "radius 2",
                    Set.of(AUDIT),
                    Optional.empty(),
                    Optional.empty(),
                    20
                )
            );
        }
    }

    @Test
    void testExclusionsUseGroupedPredicate(@TempDir Path dir) throws Exception {
        try (var storage = DuckDbStorageImpl.open(dir.resolve("kansokusha.duckdb"))) {
            storage.append(List.of(
                queued(event(
                    AUDIT,
                    NOW,
                    null,
                    null,
                    new EntityActor(ENTITY, Key.key("minecraft", "creeper")),
                    DIRT
                ), null),
                queued(event(
                    AUDIT,
                    NOW.plusSeconds(1),
                    null,
                    null,
                    new EntityActor(UUID.randomUUID(), Key.key("minecraft", "zombie")),
                    STONE
                ), null),
                queued(event(
                    AUDIT,
                    NOW.plusSeconds(2),
                    null,
                    null,
                    new PlayerActor(PLAYER_ONE),
                    DIRT
                ), null)
            ));

            var page = storage.search(request(
                "exclude actor-kind entity exclude target minecraft:dirt",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            ));

            Assertions.assertEquals(2, page.events().size());
            Assertions.assertTrue(page.events().stream().noneMatch(
                result -> actorUuid(result).equals(ENTITY)
            ));
        }
    }

    @Test
    void testExclusionsKeepRowsWhoseNullableFieldsDoNotMatch(@TempDir Path dir) throws Exception {
        try (var storage = DuckDbStorageImpl.open(dir.resolve("kansokusha.duckdb"))) {
            var noTargetAt = NOW;
            var dirtAt = NOW.plusSeconds(1);
            var playerAt = NOW.plusSeconds(2);
            var creeperAt = NOW.plusSeconds(3);
            var noWorldAt = NOW.plusSeconds(4);
            var overworldAt = NOW.plusSeconds(5);
            var worldWithoutPositionAt = NOW.plusSeconds(6);
            var exactPositionAt = NOW.plusSeconds(7);

            storage.append(List.of(
                queued(event(
                    AUDIT,
                    noTargetAt,
                    null,
                    null,
                    new PlayerActor(PLAYER_ONE),
                    null
                ), null),
                queued(event(
                    AUDIT,
                    dirtAt,
                    null,
                    null,
                    new PlayerActor(PLAYER_ONE),
                    DIRT
                ), null),
                queued(event(
                    AUDIT,
                    playerAt,
                    null,
                    null,
                    new PlayerActor(PLAYER_TWO),
                    STONE
                ), null),
                queued(event(
                    AUDIT,
                    creeperAt,
                    null,
                    null,
                    new EntityActor(ENTITY, Key.key("minecraft", "creeper")),
                    STONE
                ), null),
                queued(event(
                    AUDIT,
                    noWorldAt,
                    null,
                    null,
                    new PlayerActor(PLAYER_ONE),
                    STONE
                ), null),
                queued(event(
                    AUDIT,
                    overworldAt,
                    OVERWORLD,
                    new BlockPosition(5, 64, 5),
                    new PlayerActor(PLAYER_ONE),
                    STONE
                ), null),
                queued(event(
                    AUDIT,
                    worldWithoutPositionAt,
                    OVERWORLD,
                    null,
                    new PlayerActor(PLAYER_ONE),
                    STONE
                ), null),
                queued(event(
                    AUDIT,
                    exactPositionAt,
                    OVERWORLD,
                    new BlockPosition(1, 2, 3),
                    new PlayerActor(PLAYER_ONE),
                    STONE
                ), null)
            ));

            var excludeTarget = storage.search(request(
                "exclude target minecraft:dirt",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            ));
            Assertions.assertTrue(excludeTarget.events().stream().anyMatch(
                result -> result.occurredAt().equals(noTargetAt)
            ));
            Assertions.assertTrue(excludeTarget.events().stream().noneMatch(
                result -> result.occurredAt().equals(dirtAt)
            ));

            var excludeActorType = storage.search(request(
                "exclude actor-type minecraft:creeper",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            ));
            Assertions.assertTrue(excludeActorType.events().stream().anyMatch(
                result -> result.occurredAt().equals(playerAt)
            ));
            Assertions.assertTrue(excludeActorType.events().stream().noneMatch(
                result -> result.occurredAt().equals(creeperAt)
            ));

            var excludeWorld = storage.search(request(
                "exclude world minecraft:overworld",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            ));
            Assertions.assertTrue(excludeWorld.events().stream().anyMatch(
                result -> result.occurredAt().equals(noWorldAt)
            ));
            Assertions.assertTrue(excludeWorld.events().stream().noneMatch(
                result -> result.occurredAt().equals(overworldAt)
            ));

            var excludePosition = storage.search(request(
                "exclude position minecraft:overworld 1 2 3",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            ));
            Assertions.assertTrue(excludePosition.events().stream().anyMatch(
                result -> result.occurredAt().equals(worldWithoutPositionAt)
            ));
            Assertions.assertTrue(excludePosition.events().stream().noneMatch(
                result -> result.occurredAt().equals(exactPositionAt)
            ));
        }
    }

    @Test
    void testRepeatedValuesAreOrGroupsAndDifferentFieldsAreAnded(@TempDir Path dir) throws Exception {
        try (var storage = DuckDbStorageImpl.open(dir.resolve("kansokusha.duckdb"))) {
            storage.append(List.of(
                queued(event(
                    AUDIT,
                    NOW,
                    OVERWORLD,
                    new BlockPosition(1, 64, 1),
                    new PlayerActor(PLAYER_ONE),
                    STONE
                ), null),
                queued(event(
                    AUDIT,
                    NOW.plusSeconds(1),
                    OVERWORLD,
                    new BlockPosition(2, 64, 2),
                    new PlayerActor(PLAYER_TWO),
                    DIRT
                ), null),
                queued(event(
                    OTHER,
                    NOW.plusSeconds(2),
                    NETHER,
                    new BlockPosition(3, 64, 3),
                    new PlayerActor(PLAYER_ONE),
                    STONE
                ), null)
            ));

            var page = storage.search(request(
                "action example:audit action example:other "
                    + "target minecraft:stone target minecraft:dirt "
                    + "actor-uuid " + PLAYER_ONE,
                Set.of(AUDIT, OTHER),
                Optional.empty(),
                Optional.empty(),
                20
            ));

            Assertions.assertEquals(2, page.events().size());
            Assertions.assertTrue(page.events().stream().allMatch(
                result -> actorUuid(result).equals(PLAYER_ONE)
            ));
            Assertions.assertEquals(
                Set.of(AUDIT, OTHER),
                page.events().stream().map(SearchPage.Event::eventType).collect(
                    java.util.stream.Collectors.toSet()
                )
            );
        }
    }

    @Test
    void testFilterDoesNotScanRawPayload(@TempDir Path dir) throws Exception {
        try (var storage = DuckDbStorageImpl.open(dir.resolve("kansokusha.duckdb"))) {
            var submission = new EventSubmission(
                AUDIT,
                PayloadGeneration.FIRST,
                NOW,
                SERVER,
                null,
                null,
                new PlayerActor(PLAYER_ONE),
                null,
                EventPayload.copyOf(
                    "payload-only-needle".getBytes(java.nio.charset.StandardCharsets.UTF_8)
                )
            );
            storage.append(List.of(queued(submission, null)));

            Assertions.assertTrue(storage.search(request(
                "filter needle",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            )).events().isEmpty());
        }
    }

    @Test
    void testKeysetPaginationRemainsStableAcrossNewInsertAndSupportsBothOrders(
        @TempDir Path dir
    ) throws Exception {
        try (var storage = DuckDbStorageImpl.open(dir.resolve("kansokusha.duckdb"))) {
            storage.append(java.util.stream.IntStream.range(0, 5)
                .mapToObj(index -> queued(event(
                    AUDIT,
                    NOW,
                    null,
                    null,
                    new PlayerActor(PLAYER_ONE),
                    null
                ), null))
                .toList());

            var first = storage.search(request(
                "limit 2",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            ));
            Assertions.assertEquals(2, first.events().size());
            Assertions.assertTrue(first.previousCursor().isEmpty());
            Assertions.assertTrue(first.nextCursor().isPresent());

            storage.append(List.of(queued(event(
                AUDIT,
                NOW,
                null,
                null,
                new PlayerActor(PLAYER_TWO),
                null
            ), null)));

            var second = storage.search(request(
                "limit 2",
                Set.of(AUDIT),
                Optional.empty(),
                first.nextCursor(),
                20
            ));
            var third = storage.search(request(
                "limit 2",
                Set.of(AUDIT),
                Optional.empty(),
                second.nextCursor(),
                20
            ));

            var originalIds = new ArrayList<UUID>();
            first.events().forEach(result -> originalIds.add(result.eventId()));
            second.events().forEach(result -> originalIds.add(result.eventId()));
            third.events().forEach(result -> originalIds.add(result.eventId()));

            Assertions.assertEquals(5, originalIds.size());
            Assertions.assertEquals(5, Set.copyOf(originalIds).size());
            Assertions.assertTrue(third.nextCursor().isEmpty());

            var allNewest = storage.search(request(
                "limit 10",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            ));
            Assertions.assertEquals(6, allNewest.events().size());
            var insertedId = allNewest.events().getFirst().eventId();
            Assertions.assertFalse(originalIds.contains(insertedId));

            var previous = storage.search(request(
                "limit 2",
                Set.of(AUDIT),
                Optional.empty(),
                second.previousCursor(),
                20
            ));
            Assertions.assertEquals(
                first.events().stream().map(SearchPage.Event::eventId).toList(),
                previous.events().stream().map(SearchPage.Event::eventId).toList()
            );

            var oldest = storage.search(request(
                "order oldest limit 10",
                Set.of(AUDIT),
                Optional.empty(),
                Optional.empty(),
                20
            ));
            var expectedOldest = new ArrayList<>(
                allNewest.events().stream().map(SearchPage.Event::eventId).toList()
            );
            Collections.reverse(expectedOldest);
            Assertions.assertEquals(
                expectedOldest,
                oldest.events().stream().map(SearchPage.Event::eventId).toList()
            );
        }
    }

    @Test
    void testCountUsesSearchPredicatesAndPermissionsButIgnoresLimitAndCursor(@TempDir Path dir) throws Exception {
        try (var storage = DuckDbStorageImpl.open(dir.resolve("count.duckdb"))) {
            storage.append(List.of(
                queued(event(AUDIT, NOW, OVERWORLD, new BlockPosition(1, 64, 2), new PlayerActor(PLAYER_ONE), STONE), "match"),
                queued(event(AUDIT, NOW.plusSeconds(1), OVERWORLD, new BlockPosition(1, 64, 2), new PlayerActor(PLAYER_ONE), STONE), "match"),
                queued(event(AUDIT, NOW.plusSeconds(2), OVERWORLD, new BlockPosition(1, 64, 2), new PlayerActor(PLAYER_ONE), DIRT), "match"),
                queued(event(OTHER, NOW, OVERWORLD, new BlockPosition(1, 64, 2), new PlayerActor(PLAYER_ONE), STONE), "match"),
                queued(event(AUDIT, NOW, NETHER, new BlockPosition(1, 64, 2), new PlayerActor(PLAYER_ONE), STONE), "match")
            ));
            var input = "world minecraft:overworld filter match exclude target minecraft:dirt limit 1 count";
            var first = storage.search(request(input, Set.of(AUDIT), Optional.empty(), Optional.empty(), 10));
            Assertions.assertEquals(1, first.events().size());
            Assertions.assertEquals(2L, storage.count(request(input, Set.of(AUDIT), Optional.empty(), first.nextCursor(), 10)));
            Assertions.assertEquals(3L, storage.count(request(input, Set.of(AUDIT, OTHER), Optional.empty(), Optional.empty(), 10)));
            Assertions.assertEquals(0L, storage.count(request(input, Set.of(), Optional.empty(), Optional.empty(), 10)));
        }
    }

    private static SearchRequest request(
        String input,
        Set<Key> allowedEventTypes,
        Optional<SearchQuery.Position> origin,
        Optional<SearchRequest.Cursor> cursor,
        int defaultLimit
    ) {
        return new SearchRequest(
            SearchQueryParser.parse(input, CLOCK, ZoneOffset.UTC, origin.orElse(null)),
            new SearchRequest.Constraints(allowedEventTypes),
            cursor,
            defaultLimit
        );
    }

    private static QueuedEvent queued(EventSubmission event, String searchText) {
        return new QueuedEvent(
            event,
            event.occurredAt().toEpochMilli(),
            event.occurredAt().plus(Duration.ofDays(1)).toEpochMilli(),
            null,
            searchText
        );
    }

    private static QueuedEvent queuedLogin(UUID playerId, String username, Instant occurredAt) {
        var event = event(LOGIN, occurredAt, null, null, new PlayerActor(playerId), null);
        return new QueuedEvent(
            event,
            occurredAt.toEpochMilli(),
            occurredAt.plus(Duration.ofDays(30)).toEpochMilli(),
            username,
            null
        );
    }

    private static EventSubmission event(
        Key type,
        Instant occurredAt,
        Key world,
        BlockPosition position,
        EventActor actor,
        Key target
    ) {
        return new EventSubmission(
            type,
            PayloadGeneration.FIRST,
            occurredAt,
            world == null ? null : SERVER,
            world,
            position,
            actor,
            target,
            EventPayload.copyOf(new byte[]{1})
        );
    }

    private static UUID actorUuid(SearchPage.Event event) {
        return switch (event.actor().orElseThrow()) {
            case PlayerActor player -> player.uniqueId();
            case EntityActor entity -> entity.uniqueId();
            case BlockActor ignored -> throw new AssertionError("block actors have no UUID");
        };
    }
}
