package emu.grasscutter.scripts;

import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.server.Grid;
import emu.grasscutter.game.world.GridPosition;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.scripts.data.SceneBlock;
import emu.grasscutter.scripts.data.SceneGroup;
import emu.grasscutter.scripts.data.SceneMeta;
import emu.grasscutter.scripts.data.SceneRegion;
import emu.grasscutter.utils.JsonUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

@ExtendWith(ServerResourceFixture.class)
final class GridCacheTest {
    @Test
    void incompleteFilesCannotPoisonTheInMemoryCache(@TempDir Path dir) throws Exception {
        var file = dir.resolve("scene3_grid.json");
        for (var invalid : List.of("[{", "null", "[]", "[{},{},{}]", "[null,{},{},{},{},{}]")) {
            Files.writeString(file, invalid);
            assertTrue(SceneScriptManager.readGroupGrids(file).isEmpty(), invalid);
        }
    }

    @Test
    void readsAllSixExistingSlotsIncludingNegativeCoordinates(@TempDir Path dir) throws Exception {
        var file = dir.resolve("scene3_grid.json");
        var slots = new ArrayList<Grid>();
        for (int i = 0; i < 6; i++) {
            var grid = new Grid();
            grid.grid.put(new GridPosition(46, -15, 50), Set.of(133004901 + i));
            slots.add(grid);
        }
        String before = JsonUtils.encode(slots);
        Files.writeString(file, before);
        var loaded = SceneScriptManager.readGroupGrids(file);
        assertEquals(6, loaded.size());
        for (int i = 0; i < slots.size(); i++) {
            assertEquals(slots.get(i).getGrid(), loaded.get(i).getGrid());
        }
        assertEquals(before, Files.readString(file));
    }

    @Test
    void aNearbyTriggerIsIndexedEvenWhenTheGroupOriginIsFarAway(@TempDir Path dir)
            throws Exception {
        var block = new SceneBlock();
        block.id = 3002;
        block.setLoaded(true);
        var region = new SceneRegion();
        region.config_id = 68;
        region.pos = new Position(2157.039f, 235.408f, -1644.083f);
        var group = new SceneGroup();
        group.id = 133002901;
        group.pos = new Position(1777.423f, 221.863f, -386.480f);
        group.monsters = Map.of();
        group.gadgets = Map.of();
        group.npcs = Map.of();
        group.regions = Map.of(region.config_id, region);
        group.setLoaded(true);
        block.groups.put(group.id, group);
        var dynamic = new SceneGroup();
        dynamic.id = group.id + 1;
        dynamic.pos = region.pos;
        dynamic.dynamic_load = true;
        block.groups.put(dynamic.id, dynamic);
        var meta = new SceneMeta();
        meta.blocks = Map.of(block.id, block);

        // Use an isolated scene key and suppress writes to the server's cache directory.
        int sceneId = -376;
        var cacheField = SceneScriptManager.class.getDeclaredField("groupGridsCache");
        cacheField.setAccessible(true);
        var cache = (Map<?, ?>) cacheField.get(null);
        assertFalse(cache.containsKey(sceneId));
        try {
            var getGrids = SceneScriptManager.class.getDeclaredMethod(
                    "getGroupGrids", int.class, SceneMeta.class, boolean.class);
            getGrids.setAccessible(true);
            @SuppressWarnings("unchecked")
            var built = (List<Grid>) getGrids.invoke(null, sceneId, meta, true);
            assertEquals(6, built.size());
            assertEquals(Set.of(group.id), built.get(0).getNearbyGroups(0, region.pos));
            assertEquals(Set.of(group.id), built.get(0).getNearbyGroups(0, group.pos));
            assertTrue(built.get(0).getNearbyGroups(0, new Position()).isEmpty());
            assertFalse(dynamic.isLoaded());

            var file = dir.resolve("scene3_grid.json");
            Files.writeString(file, JsonUtils.encode(built));
            var restored = SceneScriptManager.readGroupGrids(file);
            assertEquals(Set.of(group.id), restored.get(0).getNearbyGroups(0, region.pos));
        } finally {
            cache.remove(sceneId);
        }
    }
}
