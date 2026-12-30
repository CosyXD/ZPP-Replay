package dev.nandi0813.zppreplay.play;

import dev.nandi0813.zppreplay.format.ReplayReader.Rec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;

/**
 * Picks a non-solid starting position for a replay viewer so it never spawns inside the ground or a central structure.
 */
final class ViewerSpawn {

    @FunctionalInterface
    interface ClearCheck {
        boolean isClear(double x, double y, double z);
    }

    private ViewerSpawn() {
    }

    static double[] find(World world, BoundingBox bounds, List<Rec> records, double originX, double originY,
                         double originZ) {
        return find(bounds, initialActorSpawns(records, originX, originY, originZ),
                (x, y, z) -> isClear(world, x, y, z, false),
                (x, y, z) -> isClear(world, x, y, z, true));
    }

    /** First recorded position of each actor, converted to world coordinates. */
    static List<double[]> initialActorSpawns(List<Rec> records, double originX, double originY, double originZ) {
        Map<Integer, double[]> firstByActor = new LinkedHashMap<>();
        for (Rec rec : records) {
            if (rec instanceof Rec.Pos pos && !firstByActor.containsKey(pos.actor())) {
                firstByActor.put(pos.actor(), new double[] {originX + pos.x(), originY + pos.y(), originZ + pos.z()});
            }
        }
        return new ArrayList<>(firstByActor.values());
    }

    /**
     * Prefers slightly above the midpoint of the fighters' initial positions, then nearby air, then an actor's own
     * spawn, then a vertical scan through the arena bounds.
     */
    static double[] find(BoundingBox bounds, List<double[]> actorSpawns, ClearCheck dryClear,
                         ClearCheck passableClear) {
        double[] found = search(bounds, actorSpawns, dryClear);
        if (found != null) return found;
        found = search(bounds, actorSpawns, passableClear);
        if (found != null) return found;
        if (!actorSpawns.isEmpty()) return actorSpawns.getFirst();
        return new double[] {bounds.getCenterX(), bounds.getCenterY(), bounds.getCenterZ()};
    }

    private static double[] search(BoundingBox bounds, List<double[]> actorSpawns, ClearCheck clear) {
        double minY = bounds.getMinY();
        double maxY = Math.max(minY, bounds.getMaxY() - 2.0);
        double anchorX;
        double anchorY;
        double anchorZ;
        if (!actorSpawns.isEmpty()) {
            double sumX = 0;
            double sumZ = 0;
            double maxActorY = Double.NEGATIVE_INFINITY;
            for (double[] pos : actorSpawns) {
                sumX += pos[0];
                sumZ += pos[2];
                maxActorY = Math.max(maxActorY, pos[1]);
            }
            anchorX = sumX / actorSpawns.size();
            anchorZ = sumZ / actorSpawns.size();
            anchorY = Math.clamp(maxActorY + 2.0, minY, maxY);
        } else {
            anchorX = bounds.getCenterX();
            anchorY = Math.clamp(bounds.getCenterY(), minY, maxY);
            anchorZ = bounds.getCenterZ();
        }

        if (clear.isClear(anchorX, anchorY, anchorZ)) return new double[] {anchorX, anchorY, anchorZ};
        // If lifting +2 hit a low ceiling, check +1 and +0 right below before scanning upward.
        for (int dy = 1; dy <= 2 && anchorY - dy >= minY; dy++) {
            if (clear.isClear(anchorX, anchorY - dy, anchorZ)) return new double[] {anchorX, anchorY - dy, anchorZ};
        }
        // Scan up a few blocks over small central obstacles without jumping above an indoor arena's roof.
        for (int dy = 1; dy <= 6 && anchorY + dy <= maxY; dy++) {
            if (clear.isClear(anchorX, anchorY + dy, anchorZ)) return new double[] {anchorX, anchorY + dy, anchorZ};
        }
        // Fall back to a fighter's own spawn (guaranteed inside the playable arena).
        for (double[] pos : actorSpawns) {
            double raisedY = Math.min(pos[1] + 1.0, maxY);
            if (clear.isClear(pos[0], raisedY, pos[2])) return new double[] {pos[0], raisedY, pos[2]};
            if (clear.isClear(pos[0], pos[1], pos[2])) return new double[] {pos[0], pos[1], pos[2]};
        }
        // Last resort: scan the full vertical column at the anchor.
        double startY = Math.floor(anchorY);
        for (double y = startY; y <= maxY; y += 1.0) {
            if (clear.isClear(anchorX, y, anchorZ)) return new double[] {anchorX, y, anchorZ};
        }
        for (double y = startY - 1.0; y >= minY; y -= 1.0) {
            if (clear.isClear(anchorX, y, anchorZ)) return new double[] {anchorX, y, anchorZ};
        }
        return null;
    }

    private static boolean isClear(World world, double x, double y, double z, boolean allowLiquid) {
        int footY = (int) Math.floor(y);
        int headY = (int) Math.floor(y + 1.79);
        int minBx = (int) Math.floor(x - 0.3);
        int maxBx = (int) Math.floor(x + 0.3);
        int minBz = (int) Math.floor(z - 0.3);
        int maxBz = (int) Math.floor(z + 0.3);
        for (int by = footY; by <= headY; by++) {
            for (int bx = minBx; bx <= maxBx; bx++) {
                for (int bz = minBz; bz <= maxBz; bz++) {
                    Block block = world.getBlockAt(bx, by, bz);
                    if (!block.isPassable()) return false;
                    if (!allowLiquid && block.isLiquid()) return false;
                }
            }
        }
        return true;
    }
}
