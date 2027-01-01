package emu.grasscutter.game.world;

import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.server.Grid;
import emu.grasscutter.utils.JsonUtils;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(ServerResourceFixture.class)
final class GridPositionTest {
    @Test
    void coordinatesAndCellWidthAllParticipateInLookup() {
        var hashes = new HashSet<Integer>();
        for (int x = -32; x < 32; x++) {
            for (int z = -32; z < 32; z++) {
                var cell = new GridPosition(x, z, 50);
                hashes.add(cell.hashCode());
                assertEquals(cell.hashCode(), cell.clone().hashCode());
            }
        }
        // A 32-bit value folded with its own >>> 32 used to put every key in one bucket.
        assertTrue(hashes.size() > 1024);
        assertNotEquals(new GridPosition(4, -2, 50).hashCode(),
                new GridPosition(4, -2, 100).hashCode());
    }

    @Test
    void oldSignedCellKeysRoundTripWithoutMergingWidthsOrPositions() throws Exception {
        var saved = new Grid();
        saved.grid.put(new GridPosition("(46, -15, 50)"), Set.of(133004901));
        saved.grid.put(new GridPosition(46, -15, 100), Set.of(133002901));
        saved.grid.put(new GridPosition(-46, 15, 50), Set.of(133001002));
        var loaded = JsonUtils.decode(JsonUtils.encode(saved), Grid.class);
        assertEquals(saved.grid, loaded.grid);
        assertEquals(Set.of(133004901), loaded.grid.get(new GridPosition(46, -15, 50)));
        assertEquals(Set.of(133002901), loaded.grid.get(new GridPosition(46, -15, 100)));
        assertEquals(Set.of(133001002), loaded.grid.get(new GridPosition(-46, 15, 50)));
        assertNull(loaded.grid.get(new GridPosition(46, 15, 50)));
    }
}
