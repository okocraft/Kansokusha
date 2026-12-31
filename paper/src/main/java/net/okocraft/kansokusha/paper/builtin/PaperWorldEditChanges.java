package net.okocraft.kansokusha.paper.builtin;

import net.okocraft.kansokusha.api.position.BlockPosition;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

/**
 * Accumulates the number and the bounding box of the blocks that a WorldEdit edit session changed until it is
 * drained for reporting. Writers may run on several threads.
 */
@ApiStatus.Internal
@NotNullByDefault
final class PaperWorldEditChanges {

    private int blocks;
    private int minX = Integer.MAX_VALUE;
    private int minY = Integer.MAX_VALUE;
    private int minZ = Integer.MAX_VALUE;
    private int maxX = Integer.MIN_VALUE;
    private int maxY = Integer.MIN_VALUE;
    private int maxZ = Integer.MIN_VALUE;

    synchronized void add(int x, int y, int z) {
        this.blocks++;
        this.minX = Math.min(this.minX, x);
        this.minY = Math.min(this.minY, y);
        this.minZ = Math.min(this.minZ, z);
        this.maxX = Math.max(this.maxX, x);
        this.maxY = Math.max(this.maxY, y);
        this.maxZ = Math.max(this.maxZ, z);
    }

    /** Returns what has been added since the last drain and starts over, or {@code null} when nothing changed. */
    synchronized @Nullable Snapshot drain() {
        if (this.blocks == 0) {
            return null;
        }
        var snapshot = new Snapshot(this.blocks, this.minX, this.minY, this.minZ, this.maxX, this.maxY, this.maxZ);
        this.blocks = 0;
        this.minX = Integer.MAX_VALUE;
        this.minY = Integer.MAX_VALUE;
        this.minZ = Integer.MAX_VALUE;
        this.maxX = Integer.MIN_VALUE;
        this.maxY = Integer.MIN_VALUE;
        this.maxZ = Integer.MIN_VALUE;
        return snapshot;
    }

    record Snapshot(int blocks, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

        BlockPosition center() {
            return new BlockPosition(
                Math.floorDiv(this.minX + this.maxX, 2),
                Math.floorDiv(this.minY + this.maxY, 2),
                Math.floorDiv(this.minZ + this.maxZ, 2)
            );
        }
    }
}
