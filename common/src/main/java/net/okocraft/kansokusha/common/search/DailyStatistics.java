package net.okocraft.kansokusha.common.search;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNullByDefault;

import java.time.LocalDate;
import java.util.Objects;

/**
 * What the database holds for the events that occurred on one UTC day.
 *
 * @param day   the UTC day
 * @param count the number of persisted events
 * @param bytes the size of the persisted payloads and search texts
 */
@ApiStatus.Internal
@NotNullByDefault
public record DailyStatistics(LocalDate day, long count, long bytes) {

    public DailyStatistics {
        Objects.requireNonNull(day, "day");
    }
}
