package emu.grasscutter.game.dungeons;

import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.GadgetData;
import emu.grasscutter.data.excels.ItemData;
import emu.grasscutter.data.excels.dungeon.DungeonData;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.game.world.TestWorld;
import emu.grasscutter.scripts.data.SceneBossChest;
import emu.grasscutter.scripts.data.SceneGadget;
import emu.grasscutter.utils.JsonUtils;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(ServerResourceFixture.class)
final class WeeklyFlowerSourceTest {
    private static DungeonData dungeon(int id, int level, int material) {
        String json = """
                {"id":%d,"sceneId":99000035,"showLevel":%d,"type":"DUNGEON_BOSS",
                 "subType":"DUNGEON_SUB_BOSS","rewardPreviewData":{"previewItems":[{"id":%d}]}}
                """.formatted(id, level, material);
        return JsonUtils.decode(json, DungeonData.class);
    }

    private static int resolve(DungeonData dungeon, String tag) {
        return WeeklyBossDropResolver.resolveRoot(
                dungeon,
                tag,
                level -> level == 60
                        ? Map.of("first", 1, "second", 2, "stale", 3)
                        : Map.of("first", 10, "second", 20, "stale", 30, "bad", 40),
                root -> switch (root) {
                    case 1, 2, 3 -> Set.of(113021);
                    case 10, 20 -> Set.of(113013);
                    case 30 -> Set.of(113017);
                    case 40 -> Set.of(113013, 99999999);
                    default -> Set.of();
                });
    }

    @Test
    void nativeTagDisambiguatesVariantsButCannotOverrideRewardValidation() {
        var items = GameData.getItemDataMap();
        var previous = items.put(113013, JsonUtils.decode("{\"id\":113013}", ItemData.class));
        try {
            var data = dungeon(999, 90, 113013);
            assertEquals(0, resolve(data, null));
            assertEquals(20, resolve(data, "second"));
            assertEquals(10, resolve(data, "first"));
            assertEquals(0, resolve(data, "bad"));
            assertEquals(0, resolve(data, "absent"));
            assertEquals(0, resolve(data, "stale"));
        } finally {
            if (previous == null) items.remove(113013);
            else items.put(113013, previous);
        }
    }

    @Test
    void solventOnlyTierRequiresMatchingSiblingAndPaysTheLowTierRoot() {
        var items = GameData.getItemDataMap();
        var solvent = items.put(113021, JsonUtils.decode("{\"id\":113021}", ItemData.class));
        var material = items.put(113013, JsonUtils.decode("{\"id\":113013}", ItemData.class));
        var higher = dungeon(99000036, 90, 113013);
        var all = GameData.getDungeonDataMap();
        var previous = all.put(higher.getId(), higher);
        try {
            var low = dungeon(99000037, 60, 113021);
            assertEquals(0, resolve(low, null));
            assertEquals(0, resolve(low, "absent"));
            assertEquals(0, resolve(low, "stale"));
            assertEquals(2, resolve(low, "second"));
            all.remove(higher.getId());
            assertEquals(0, resolve(low, "second"));
        } finally {
            if (previous == null) all.remove(higher.getId());
            else all.put(higher.getId(), previous);
            if (solvent == null) items.remove(113021);
            else items.put(113021, solvent);
            if (material == null) items.remove(113013);
            else items.put(113013, material);
        }
    }

    @Test
    void nativeCostAndTagMustAgreeWithinTheClaimingGroup() {
        int id = 99000036;
        var data = GameData.getGadgetDataMap();
        var old = data.put(id, JsonUtils.decode("{\"id\":" + id + "}", GadgetData.class));
        try {
            checkFlowerSources(id);
        } finally {
            if (old == null) data.remove(id);
            else data.put(id, old);
        }
    }

    private void checkFlowerSources(int id) {
        var world = TestWorld.create(new TestWorld.TestPlayer());
        var scene = new TestWorld.TestScene(world, 20025, SceneType.SCENE_DUNGEON);
        var dm = new DungeonManager(scene, JsonUtils.decode("{\"id\":2025}", DungeonData.class));
        var flower = new EntityGadget(scene, id, new Position());
        var meta = new SceneGadget();
        meta.boss_chest = new SceneBossChest();
        meta.boss_chest.resin = 60;
        meta.drop_tag = "first";
        flower.setMetaGadget(meta);
        flower.setGroupId(11);
        scene.getEntities().put(flower.getId(), flower);

        var second = new EntityGadget(scene, id, new Position());
        var other = new SceneGadget();
        other.boss_chest = new SceneBossChest();
        other.boss_chest.resin = 60;
        other.drop_tag = "second";
        second.setMetaGadget(other);
        second.setGroupId(12);
        scene.getEntities().put(second.getId(), second);

        var expected = new DomainStatueDropService.BossFlower(60, "first");
        assertEquals(expected, DomainStatueDropService.nativeBossFlower(dm, 11));
        second.setGroupId(11);
        assertNull(DomainStatueDropService.nativeBossFlower(dm, 11));
        other.drop_tag = "first";
        assertEquals(expected, DomainStatueDropService.nativeBossFlower(dm, 11));
        other.boss_chest.resin = 30;
        assertNull(DomainStatueDropService.nativeBossFlower(dm, 11));
    }
}
