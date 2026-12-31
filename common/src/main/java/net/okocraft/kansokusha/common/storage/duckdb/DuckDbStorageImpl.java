package net.okocraft.kansokusha.common.storage.duckdb;

import net.kyori.adventure.key.Key;
import net.okocraft.kansokusha.api.actor.BlockActor;
import net.okocraft.kansokusha.api.actor.EntityActor;
import net.okocraft.kansokusha.api.actor.EventActor;
import net.okocraft.kansokusha.api.actor.PlayerActor;
import net.okocraft.kansokusha.common.id.TimeBasedUUID;
import net.okocraft.kansokusha.common.search.DailyStatistics;
import net.okocraft.kansokusha.common.search.DatabaseHealth;
import net.okocraft.kansokusha.common.search.EventDetail;
import net.okocraft.kansokusha.common.search.EventTypeStatistics;
import net.okocraft.kansokusha.common.search.SearchMetadata;
import net.okocraft.kansokusha.common.search.SearchPage;
import net.okocraft.kansokusha.common.search.SearchRequest;
import net.okocraft.kansokusha.common.storage.OccurredRange;
import net.okocraft.kansokusha.common.storage.QueuedEvent;
import net.okocraft.kansokusha.common.storage.Storage;
import org.duckdb.DuckDBAppender;
import org.duckdb.DuckDBConnection;
import org.duckdb.DuckDBDriver;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;

/**
 * DuckDB-backed storage implementation loaded in an isolated class loader.
 */
@NotNullByDefault
public final class DuckDbStorageImpl implements Storage {

    private static final String CREATE_EVENTS_TABLE = """
        CREATE TABLE IF NOT EXISTS events (
            event_id UUID NOT NULL,
            event_type VARCHAR NOT NULL,
            payload_generation INTEGER NOT NULL,
            occurred_at TIMESTAMP_MS NOT NULL,
            server VARCHAR,
            world VARCHAR,
            x INTEGER,
            y INTEGER,
            z INTEGER,
            actor_kind VARCHAR,
            actor_uuid UUID,
            actor_type VARCHAR,
            target_type VARCHAR,
            expires_at TIMESTAMP_MS NOT NULL,
            payload BLOB NOT NULL,
            search_text VARCHAR
        )
        """;

    private static final List<String> EVENTS_COLUMNS = List.of(
        "event_id",
        "event_type",
        "payload_generation",
        "occurred_at",
        "server",
        "world",
        "x",
        "y",
        "z",
        "actor_kind",
        "actor_uuid",
        "actor_type",
        "target_type",
        "expires_at",
        "payload",
        "search_text"
    );

    private static final String CREATE_PLAYER_NAMES_TABLE = """
        CREATE TABLE IF NOT EXISTS player_names (
            player_uuid UUID NOT NULL,
            name VARCHAR NOT NULL,
            last_seen TIMESTAMP_MS NOT NULL,
            PRIMARY KEY (player_uuid, name)
        )
        """;

    private static final List<String> PLAYER_NAMES_COLUMNS = List.of(
        "player_uuid",
        "name",
        "last_seen"
    );

    private static final String CREATE_METADATA_TABLE = """
        CREATE TABLE IF NOT EXISTS metadata (
            name VARCHAR NOT NULL PRIMARY KEY,
            value VARCHAR NOT NULL
        )
        """;

    private static final List<String> METADATA_COLUMNS = List.of("name", "value");

    private static final String APPLIED_RETENTION = "applied_retention";

    private static final long RANGE_BUCKET_MILLIS = 60_000;

    private static final int DAILY_STATISTICS_DAYS = 60;

    private static final byte[] PLAYER_ACTOR_KIND = "player".getBytes(StandardCharsets.UTF_8);
    private static final byte[] ENTITY_ACTOR_KIND = "entity".getBytes(StandardCharsets.UTF_8);
    private static final byte[] BLOCK_ACTOR_KIND = "block".getBytes(StandardCharsets.UTF_8);

    // Bound the cache so dynamically created world keys cannot make it grow indefinitely.
    private static final int MAX_CACHED_KEYS = 4096;

    private final Path filepath;
    private final DuckDBConnection connection;
    // Key#asString() concatenates on every call, and the appender encodes strings to UTF-8 on every call.
    private final Map<Key, byte[]> encodedKeys = new HashMap<>();
    private @Nullable DuckDBAppender appender;

    private DuckDbStorageImpl(Path filepath, DuckDBConnection connection) {
        this.filepath = filepath;
        this.connection = connection;
    }

    public static DuckDbStorageImpl open(Path filepath) throws IOException, SQLException {
        return open(filepath, "", 0);
    }

    public static DuckDbStorageImpl open(Path filepath, String memoryLimit, int threads) throws IOException, SQLException {
        var absolutePath = filepath.toAbsolutePath();
        Files.createDirectories(absolutePath.getParent());

        var properties = new Properties();
        if (!memoryLimit.isEmpty()) {
            properties.setProperty("memory_limit", memoryLimit);
        }
        if (threads > 0) {
            properties.setProperty("threads", Integer.toString(threads));
        }
        var connection = (DuckDBConnection) new DuckDBDriver().connect("jdbc:duckdb:" + absolutePath, properties);
        try (var statement = connection.createStatement()) {
            statement.execute(CREATE_EVENTS_TABLE);
            verifyColumns(statement, "events", EVENTS_COLUMNS);
            statement.execute(CREATE_PLAYER_NAMES_TABLE);
            verifyColumns(statement, "player_names", PLAYER_NAMES_COLUMNS);
            statement.execute(CREATE_METADATA_TABLE);
            verifyColumns(statement, "metadata", METADATA_COLUMNS);
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
        connection.setAutoCommit(false);
        return new DuckDbStorageImpl(absolutePath, connection);
    }

    @Override
    public void append(List<QueuedEvent> events) throws SQLException {
        try {
            var appender = this.appender();
            for (var queued : events) {
                this.appendEvent(appender, queued);
            }
            appender.flush();
            this.recordPlayerNames(events);
            this.connection.commit();
        } catch (SQLException | RuntimeException e) {
            this.discardAppender(e);
            this.rollback(e);
            throw e;
        }
    }

    private void appendEvent(DuckDBAppender appender, QueuedEvent queued) throws SQLException {
        var event = queued.submission();
        appender.beginRow()
            .append(TimeBasedUUID.generate())
            .append(this.encode(event.eventType()))
            .append(event.payloadGeneration().value())
            .appendEpochMillis(queued.occurredAtMillis());
        this.appendNullable(appender, event.serverKey());
        this.appendNullable(appender, event.worldKey());

        var position = event.position();
        if (position == null) {
            appender.appendNull().appendNull().appendNull();
        } else {
            appender.append(position.x()).append(position.y()).append(position.z());
        }

        this.appendActor(appender, event.actor());
        this.appendNullable(appender, event.targetType());

        appender.appendEpochMillis(queued.expiresAtMillis())
            .append(event.payload().unsafeBytes());
        var searchText = queued.searchText();
        if (searchText == null) {
            appender.appendNull();
        } else {
            appender.append(searchText);
        }
        appender.endRow();
    }

    private void recordPlayerNames(List<QueuedEvent> events) throws SQLException {
        try (var statement = this.connection.prepareStatement("""
            INSERT INTO player_names (player_uuid, name, last_seen)
            VALUES (?, ?, epoch_ms(?))
            ON CONFLICT DO UPDATE SET last_seen = greatest(last_seen, excluded.last_seen)
            """)) {
            for (var queued : events) {
                var name = queued.playerName();
                if (name != null && queued.submission().actor() instanceof PlayerActor player) {
                    statement.setObject(1, player.uniqueId());
                    statement.setString(2, name);
                    statement.setLong(3, queued.occurredAtMillis());
                    statement.executeUpdate();
                }
            }
        }
    }

    @Override
    public List<String> offlinePlayerNames() throws SQLException {
        var names = new ArrayList<String>();
        try (var statement = this.connection.createStatement();
             var rows = statement.executeQuery("""
                 SELECT arg_max(name, last_seen)
                 FROM player_names
                 GROUP BY lower(name)
                 ORDER BY lower(name)
                 """)) {
            while (rows.next()) {
                names.add(rows.getString(1));
            }
        }
        return List.copyOf(names);
    }

    @Override
    public Optional<EventDetail> findEvent(UUID eventId) throws SQLException {
        return DuckDbEventSearch.find(this.connection, Objects.requireNonNull(eventId, "eventId"));
    }

    @Override
    public SearchPage search(SearchRequest request) throws SQLException {
        return DuckDbEventSearch.search(this.connection, request);
    }

    @Override
    public long count(SearchRequest request) throws SQLException {
        return DuckDbEventSearch.count(this.connection, request);
    }

    @Override
    public SearchMetadata searchMetadata() throws SQLException {
        var eventTypes = new LinkedHashSet<Key>();
        var worlds = new LinkedHashMap<Key, LinkedHashSet<Key>>();
        var actorTypes = new LinkedHashMap<Key, LinkedHashSet<Key>>();
        var targetTypes = new LinkedHashMap<Key, LinkedHashSet<Key>>();

        try (var statement = this.connection.createStatement();
             var rows = statement.executeQuery("""
                 SELECT event_type, category, value
                 FROM (
                     SELECT DISTINCT event_type, 'event' AS category, NULL AS value FROM events
                     UNION
                     SELECT DISTINCT event_type, 'world', world
                     FROM events
                     WHERE world IS NOT NULL
                     UNION
                     SELECT DISTINCT event_type, 'actor', actor_type
                     FROM events
                     WHERE actor_type IS NOT NULL
                     UNION
                     SELECT DISTINCT event_type, 'target', target_type
                     FROM events
                     WHERE target_type IS NOT NULL
                 )
                 ORDER BY event_type, category, value
                 """)) {
            while (rows.next()) {
                var eventType = Key.key(rows.getString("event_type"));
                eventTypes.add(eventType);
                var value = rows.getString("value");
                switch (rows.getString("category")) {
                    case "event" -> {
                        // The event row keeps types with no world/actor/target metadata visible.
                    }
                    case "world" -> metadataValues(worlds, eventType).add(Key.key(value));
                    case "actor" -> metadataValues(actorTypes, eventType).add(Key.key(value));
                    case "target" -> metadataValues(targetTypes, eventType).add(Key.key(value));
                    default -> throw new SQLException("Unexpected search metadata category.");
                }
            }
        }

        var events = new LinkedHashMap<Key, SearchMetadata.EventValues>();
        for (var eventType : eventTypes) {
            events.put(
                eventType,
                new SearchMetadata.EventValues(
                    Set.copyOf(worlds.getOrDefault(eventType, new LinkedHashSet<>())),
                    Set.copyOf(actorTypes.getOrDefault(eventType, new LinkedHashSet<>())),
                    Set.copyOf(targetTypes.getOrDefault(eventType, new LinkedHashSet<>()))
                )
            );
        }
        return new SearchMetadata(events);
    }

    private static LinkedHashSet<Key> metadataValues(
        Map<Key, LinkedHashSet<Key>> values,
        Key eventType
    ) {
        return values.computeIfAbsent(eventType, ignored -> new LinkedHashSet<>());
    }

    @Override
    public DatabaseHealth.Stored health() throws SQLException {
        long events;
        Optional<Instant> oldest;
        Optional<Instant> newest;
        // DuckDB can answer these aggregates from exact partition statistics.
        try (var statement = this.connection.createStatement();
             var rows = statement.executeQuery(
                 "SELECT count(*), epoch_ms(min(occurred_at)), epoch_ms(max(occurred_at)) FROM events"
             )) {
            rows.next();
            events = rows.getLong(1);
            oldest = optionalInstant(rows, 2);
            newest = optionalInstant(rows, 3);
        }

        long playerNames;
        try (var statement = this.connection.createStatement();
             var rows = statement.executeQuery("SELECT count(*) FROM player_names")) {
            rows.next();
            playerNames = rows.getLong(1);
        }

        long usedBytes = 0;
        long freeBytes = 0;
        try (var statement = this.connection.createStatement();
             var rows = statement.executeQuery(
                 "SELECT block_size * used_blocks, block_size * free_blocks FROM pragma_database_size() WHERE database_name = current_database()"
             )) {
            if (rows.next()) {
                usedBytes = rows.getLong(1);
                freeBytes = rows.getLong(2);
            }
        }

        return new DatabaseHealth.Stored(
            events,
            playerNames,
            oldest,
            newest,
            fileSize(this.filepath),
            fileSize(this.filepath.resolveSibling(this.filepath.getFileName() + ".wal")),
            usedBytes,
            freeBytes
        );
    }

    @Override
    public Map<Key, EventTypeStatistics> eventStatisticsByType(Instant recentSince) throws SQLException {
        // A duplicated connection reads a committed snapshot concurrently with the writer.
        var statistics = new LinkedHashMap<Key, EventTypeStatistics>();
        try (var reader = this.connection.duplicate();
             var statement = reader.prepareStatement("""
                 SELECT event_type,
                        count(*),
                        count(*) FILTER (WHERE epoch_ms(occurred_at) >= ?),
                        epoch_ms(max(occurred_at)),
                        sum(octet_length(payload) + coalesce(strlen(search_text), 0))
                 FROM events
                 GROUP BY event_type
                 """)) {
            statement.setLong(1, recentSince.toEpochMilli());
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    statistics.put(
                        Key.key(rows.getString(1)),
                        new EventTypeStatistics(rows.getLong(2), rows.getLong(3), optionalInstant(rows, 4), rows.getLong(5))
                    );
                }
            }
        }
        return statistics;
    }

    @Override
    public List<DailyStatistics> dailyStatistics(@Nullable Key eventType) throws SQLException {
        var days = new ArrayList<DailyStatistics>();
        // The day is read as text because java.sql.Date would be shifted by the JVM's time zone.
        try (var reader = this.connection.duplicate();
             var statement = reader.prepareStatement("""
                 SELECT CAST(CAST(occurred_at AS DATE) AS VARCHAR) AS day,
                        count(*),
                        sum(octet_length(payload) + coalesce(strlen(search_text), 0))
                 FROM events
                 WHERE ? IS NULL OR event_type = ?
                 GROUP BY day
                 ORDER BY day DESC
                 LIMIT ?
                 """)) {
            var type = eventType == null ? null : eventType.asString();
            statement.setString(1, type);
            statement.setString(2, type);
            statement.setInt(3, DAILY_STATISTICS_DAYS);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    days.add(new DailyStatistics(LocalDate.parse(rows.getString(1)), rows.getLong(2), rows.getLong(3)));
                }
            }
        }
        return days.reversed();
    }

    private static Optional<Instant> optionalInstant(ResultSet rows, int column) throws SQLException {
        var millis = rows.getLong(column);
        return rows.wasNull() ? Optional.empty() : Optional.of(Instant.ofEpochMilli(millis));
    }

    private static long fileSize(Path file) {
        try {
            return Files.exists(file) ? Files.size(file) : 0;
        } catch (IOException e) {
            return 0;
        }
    }

    @Override
    public int deleteExpired(Instant now, Set<Key> archivedEventTypes) throws SQLException {
        var condition = expiredCondition(now);
        if (!archivedEventTypes.isEmpty()) {
            condition += " AND event_type NOT IN " + inList(archivedEventTypes);
        }
        try (var statement = this.connection.createStatement()) {
            var deleted = statement.executeUpdate("DELETE FROM events WHERE " + condition);
            this.connection.commit();
            return deleted;
        } catch (SQLException | RuntimeException e) {
            this.rollback(e);
            throw e;
        }
    }

    @Override
    public long archiveExpired(Instant now, Set<Key> eventTypes, Path archiveFile) throws SQLException, IOException {
        if (eventTypes.isEmpty()) {
            return 0;
        }

        var condition = expiredCondition(now) + " AND event_type IN " + inList(eventTypes);
        var target = archiveFile.toAbsolutePath();
        Path temporary = null;
        try (var statement = this.connection.createStatement()) {
            long expired;
            try (var rows = statement.executeQuery("SELECT count(*) FROM events WHERE " + condition)) {
                rows.next();
                expired = rows.getLong(1);
            }
            if (expired == 0) {
                this.connection.commit();
                return 0;
            }
            if (Files.exists(target)) {
                throw new FileAlreadyExistsException(target.toString());
            }

            Files.createDirectories(target.getParent());
            temporary = target.resolveSibling(target.getFileName() + ".tmp");
            Files.deleteIfExists(temporary);
            statement.execute(
                "COPY (SELECT * FROM events WHERE " + condition + " ORDER BY occurred_at, event_id) TO "
                    + literal(temporary.toString()) + " (FORMAT parquet, COMPRESSION zstd)"
            );
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            moveWithoutReplacing(temporary, target);
            temporary = null;

            // Publish the archive before deleting rows. A failed delete can cause duplicate archives.
            var deleted = statement.executeUpdate("DELETE FROM events WHERE " + condition);
            this.connection.commit();
            return deleted;
        } catch (SQLException | IOException | RuntimeException e) {
            this.rollback(e);
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException suppressed) {
                    e.addSuppressed(suppressed);
                }
            }
            throw e;
        }
    }

    @Override
    public Optional<String> appliedRetention() throws SQLException {
        try (var statement = this.connection.prepareStatement("SELECT value FROM metadata WHERE name = ?")) {
            statement.setString(1, APPLIED_RETENTION);
            try (var rows = statement.executeQuery()) {
                return rows.next() ? Optional.of(rows.getString(1)) : Optional.empty();
            }
        } finally {
            // Ends the read transaction opened with auto-commit disabled.
            this.connection.commit();
        }
    }

    @Override
    public void recordAppliedRetention(String retention) throws SQLException {
        try (var statement = this.connection.prepareStatement(
            "INSERT OR REPLACE INTO metadata (name, value) VALUES (?, ?)"
        )) {
            statement.setString(1, APPLIED_RETENTION);
            statement.setString(2, retention);
            statement.executeUpdate();
            this.connection.commit();
        } catch (SQLException | RuntimeException e) {
            this.rollback(e);
            throw e;
        }
    }

    @Override
    public List<OccurredRange> expiryRecalculationRanges(long maxEvents) throws SQLException {
        // Counts events per minute in one scan, then merges consecutive minutes up to maxEvents.
        // A single minute holding more than maxEvents events becomes a range of its own.
        var ranges = new ArrayList<OccurredRange>();
        try (var reader = this.connection.duplicate();
             var statement = reader.createStatement();
             var rows = statement.executeQuery(
                 "SELECT epoch_ms(occurred_at) // " + RANGE_BUCKET_MILLIS + " AS bucket, count(*) "
                     + "FROM events GROUP BY bucket ORDER BY bucket"
             )) {
            long start = 0;
            long end = 0;
            long count = 0;
            while (rows.next()) {
                var bucketStart = rows.getLong(1) * RANGE_BUCKET_MILLIS;
                var events = rows.getLong(2);
                if (count > 0 && count + events > maxEvents) {
                    ranges.add(new OccurredRange(Instant.ofEpochMilli(start), Instant.ofEpochMilli(end)));
                    count = 0;
                }
                if (count == 0) {
                    start = bucketStart;
                }
                end = bucketStart + RANGE_BUCKET_MILLIS;
                count += events;
            }
            if (count > 0) {
                ranges.add(new OccurredRange(Instant.ofEpochMilli(start), Instant.ofEpochMilli(end)));
            }
        }
        return ranges;
    }

    @Override
    public long recalculateExpiry(
        Instant from,
        Instant to,
        Map<Key, Long> retentionMillis,
        long defaultRetentionMillis
    ) throws SQLException {
        String retention;
        if (retentionMillis.isEmpty()) {
            retention = Long.toString(defaultRetentionMillis);
        } else {
            var cases = new StringBuilder("CASE event_type");
            for (var entry : retentionMillis.entrySet()) {
                cases.append(" WHEN ").append(literal(entry.getKey().asString()))
                    .append(" THEN ").append(entry.getValue().longValue());
            }
            retention = cases.append(" ELSE ").append(defaultRetentionMillis).append(" END").toString();
        }
        // The same millisecond arithmetic as at submission, so unchanged events compare equal.
        var expiry = "epoch_ms(epoch_ms(occurred_at) + (" + retention + ")::BIGINT)";
        try (var statement = this.connection.createStatement()) {
            var updated = statement.executeUpdate(
                "UPDATE events SET expires_at = " + expiry
                    + " WHERE occurred_at >= epoch_ms(" + from.toEpochMilli() + "::BIGINT)"
                    + " AND occurred_at < epoch_ms(" + to.toEpochMilli() + "::BIGINT)"
                    + " AND expires_at <> " + expiry
            );
            this.connection.commit();
            return updated;
        } catch (SQLException | RuntimeException e) {
            this.rollback(e);
            throw e;
        }
    }

    private static String expiredCondition(Instant now) {
        return "expires_at <= epoch_ms(" + now.toEpochMilli() + "::BIGINT)";
    }

    private static String inList(Set<Key> eventTypes) {
        var joiner = new StringJoiner(", ", "(", ")");
        for (var eventType : eventTypes) {
            joiner.add(literal(eventType.asString()));
        }
        return joiner.toString();
    }

    private static String literal(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    private static void moveWithoutReplacing(Path source, Path target) throws IOException {
        if (Files.exists(target)) {
            throw new FileAlreadyExistsException(target.toString());
        }
        try {
            // Publish the completed file atomically when the filesystem supports it.
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target);
        }
    }

    private DuckDBAppender appender() throws SQLException {
        var appender = this.appender;
        if (appender == null) {
            appender = this.connection.createAppender(DuckDBConnection.DEFAULT_SCHEMA, "events");
            this.appender = appender;
        }
        return appender;
    }

    private static void verifyColumns(
        Statement statement,
        String tableName,
        List<String> expectedColumns
    ) throws SQLException {
        var columns = new ArrayList<String>();
        try (var rows = statement.executeQuery(
            "SELECT column_name FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND table_name = '" + tableName + "' "
                + "ORDER BY ordinal_position"
        )) {
            while (rows.next()) {
                columns.add(rows.getString(1));
            }
        }
        if (!columns.equals(expectedColumns)) {
            throw new SQLException(
                "The " + tableName + " table has unsupported columns " + columns
                    + " (expected " + expectedColumns
                    + "). The database was created by an incompatible version of Kansokusha."
            );
        }
    }

    private void appendActor(DuckDBAppender appender, @Nullable EventActor actor) throws SQLException {
        switch (actor) {
            case null -> appender.appendNull().appendNull().appendNull();
            case PlayerActor player -> appender.append(PLAYER_ACTOR_KIND)
                .append(player.uniqueId())
                .appendNull();
            case EntityActor entity -> appender.append(ENTITY_ACTOR_KIND)
                .append(entity.uniqueId())
                .append(this.encode(entity.entityType()));
            case BlockActor block -> appender.append(BLOCK_ACTOR_KIND)
                .appendNull()
                .append(this.encode(block.blockType()));
        }
    }

    private void appendNullable(DuckDBAppender appender, @Nullable Key key) throws SQLException {
        if (key == null) {
            appender.appendNull();
        } else {
            appender.append(this.encode(key));
        }
    }

    private byte[] encode(Key key) {
        var encoded = this.encodedKeys.get(key);
        if (encoded == null) {
            if (this.encodedKeys.size() >= MAX_CACHED_KEYS) {
                this.encodedKeys.clear();
            }
            encoded = key.asString().getBytes(StandardCharsets.UTF_8);
            this.encodedKeys.put(key, encoded);
        }
        return encoded;
    }

    private void discardAppender(Exception failure) {
        var appender = this.appender;
        this.appender = null;
        if (appender == null) {
            return;
        }

        try {
            appender.close();
        } catch (SQLException e) {
            failure.addSuppressed(e);
        }
    }

    private void rollback(Exception failure) {
        try {
            this.connection.rollback();
        } catch (SQLException e) {
            failure.addSuppressed(e);
        }
    }

    @Override
    public void close() throws SQLException {
        SQLException failure = null;
        var appender = this.appender;
        this.appender = null;

        if (appender != null) {
            try {
                appender.close();
            } catch (SQLException e) {
                failure = e;
            }
        }

        try {
            this.connection.close();
        } catch (SQLException e) {
            if (failure == null) {
                failure = e;
            } else {
                failure.addSuppressed(e);
            }
        }

        if (failure != null) {
            throw failure;
        }
    }
}
