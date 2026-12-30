package dev.nandi0813.zppreplay.play;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.nandi0813.zppreplay.format.ReplayReader.Rec;
import java.util.List;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;

class ViewerSpawnTest {

    @Test
    void avoidsGroundWhenBoundsCenterIsUnderground() {
        // Floor at y=100, deep underside minY=0, maxY=120 -> bounds centerY=60 is underground.
        BoundingBox bounds = new BoundingBox(0, 0, 0, 40, 120, 40);
        List<Rec> records = List.of(
                new Rec.Pos(0, 10f, 100f, 20f, (byte) 0, (byte) 0, (byte) 0),
                new Rec.Pos(1, 30f, 100f, 20f, (byte) 0, (byte) 0, (byte) 0));
        List<double[]> spawns = ViewerSpawn.initialActorSpawns(records, 0, 0, 0);

        double[] chosen = ViewerSpawn.find(bounds, spawns, (x, y, z) -> y >= 100.0, (x, y, z) -> y >= 100.0);

        assertEquals(20.0, chosen[0]);
        assertEquals(102.0, chosen[1]);
        assertEquals(20.0, chosen[2]);
    }

    @Test
    void scansOverSmallCentralObstacle() {
        BoundingBox bounds = new BoundingBox(0, 60, 0, 40, 90, 40);
        List<double[]> spawns = List.of(new double[] {10, 65, 20}, new double[] {30, 65, 20});
        // Central hill at x=20, z=20 rises up to y=68 (clear at y >= 69)
        ViewerSpawn.ClearCheck clear = (x, y, z) -> {
            if (Math.abs(x - 20) < 3 && Math.abs(z - 20) < 3) return y >= 69.0;
            return y >= 65.0;
        };

        double[] chosen = ViewerSpawn.find(bounds, spawns, clear, clear);

        assertEquals(20.0, chosen[0]);
        assertEquals(69.0, chosen[1]);
        assertEquals(20.0, chosen[2]);
    }

    @Test
    void fallsBackToActorSpawnInsteadOfJumpingAboveIndoorRoof() {
        // Indoor room y=61..74, solid roof y=75, air above roof y=76..85, solid central pillar y=60..75.
        BoundingBox bounds = new BoundingBox(0, 60, 0, 40, 85, 40);
        List<double[]> spawns = List.of(new double[] {10, 61, 20}, new double[] {30, 61, 20});
        ViewerSpawn.ClearCheck clear = (x, y, z) -> {
            if (y >= 76.0) return true; // outside on roof
            if (y < 61.0 || y + 1.79 >= 75.0) return false; // floor or roof
            return !(Math.abs(x - 20) < 2 && Math.abs(z - 20) < 2); // central pillar
        };

        double[] chosen = ViewerSpawn.find(bounds, spawns, clear, clear);

        assertEquals(10.0, chosen[0]);
        assertEquals(62.0, chosen[1]);
        assertEquals(20.0, chosen[2]);
    }

    @Test
    void emptyReplayScansUpOutOfGround() {
        BoundingBox bounds = new BoundingBox(0, 0, 0, 40, 120, 40);
        // Solid ground up to y=80; centerY=60 is inside ground.
        ViewerSpawn.ClearCheck clear = (x, y, z) -> y >= 81.0;

        double[] chosen = ViewerSpawn.find(bounds, List.of(), clear, clear);

        assertEquals(20.0, chosen[0]);
        assertTrue(chosen[1] >= 81.0);
        assertEquals(20.0, chosen[2]);
    }

    @Test
    void dropsBelowLowCeilingBeforeScanningUp() {
        BoundingBox bounds = new BoundingBox(0, 60, 0, 40, 70, 40);
        List<double[]> spawns = List.of(new double[] {10, 61, 20}, new double[] {30, 61, 20});
        // Ceiling blocks y >= 63, so anchorY=63 is blocked while y=62 is clear.
        ViewerSpawn.ClearCheck clear = (x, y, z) -> y >= 61.0 && y <= 62.0;

        double[] chosen = ViewerSpawn.find(bounds, spawns, clear, clear);

        assertEquals(20.0, chosen[0]);
        assertEquals(62.0, chosen[1]);
        assertEquals(20.0, chosen[2]);
    }
}
