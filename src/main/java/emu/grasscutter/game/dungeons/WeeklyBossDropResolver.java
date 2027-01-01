package emu.grasscutter.game.dungeons;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.dungeon.DungeonData;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

/**
 * Match native weekly reward roots against the dungeon preview. Elemental variants can share
 * the same talent materials, so use the claiming flower's native tag when available.
 */
final class WeeklyBossDropResolver {
    private WeeklyBossDropResolver() {}

    /** Weekly difficulties and Azhdaha elemental variants share exclusive talent materials. */
    static int bossIdentity(Set<Integer> advertisedItems) {
        if (advertisedItems == null) return 0;
        return advertisedItems.stream()
                .filter(id -> id >= 113000 && id < 114000 && id != 113021)
                .min(Integer::compareTo)
                .orElse(0);
    }

    /**
     * Lowest-difficulty rows (e.g. 103, 2020) advertise no talent material, so fall back to a
     * sibling weekly-boss row in the same scene; without this those claims would be refused.
     */
    static int bossIdentity(DungeonData data) {
        var source = identitySource(data);
        return source == null ? 0 : bossIdentity(advertisedItems(source));
    }

    private static DungeonData identitySource(DungeonData data) {
        if (data == null || bossIdentity(advertisedItems(data)) > 0) return data;
        var all = GameData.getDungeonDataMap();
        if (all == null) return null;
        return all.values().stream()
                .filter(d -> d != null
                        && d.getId() != data.getId()
                        && d.getSceneId() == data.getSceneId()
                        && d.getType() == data.getType()
                        && d.getSubType() == data.getSubType()
                        && bossIdentity(advertisedItems(d)) > 0)
                .min(Comparator.comparingInt((DungeonData d) -> bossIdentity(advertisedItems(d)))
                        .thenComparingInt(DungeonData::getId))
                .orElse(null);
    }

    private static Set<Integer> advertisedItems(DungeonData data) {
        var preview = data.getRewardPreviewData();
        if (preview == null && data.getPassRewardPreviewID() > 0) {
            preview =
                    emu.grasscutter.data.GameData.getRewardPreviewDataMap()
                            .get(data.getPassRewardPreviewID());
        }
        return preview == null ? null : preview.getAdvertisedItemIds();
    }

    static int resolveRoot(
            DungeonData data,
            String tag,
            IntFunction<Map<String, Integer>> rootsAtLevel,
            IntFunction<Set<Integer>> leafIds) {
        var identity = identitySource(data);
        if (identity == null) return 0;
        var roots = rootsAtLevel.apply(data.getShowLevel());
        if (tag == null) {
            if (identity != data) return 0;
            return matchRoot(roots, leafIds, advertisedItems(data));
        }

        // A low tier can advertise only Dream Solvent. Some unrelated dungeons also reuse
        // a flower tag. Verify the same tag against a sibling's exclusive materials first.
        if (identity != data && !matches(
                rootsAtLevel.apply(identity.getShowLevel()).get(tag),
                leafIds, bossMaterials(advertisedItems(identity)))) return 0;

        var root = roots.get(tag);
        var advertised = advertisedItems(data);
        if (advertised == null || !matches(root, leafIds, bossMaterials(advertised))) return 0;
        return root;
    }

    private static boolean matches(
            Integer root, IntFunction<Set<Integer>> leafIds, Set<Integer> expected) {
        if (root == null || root <= 0 || expected.isEmpty()) return false;
        var source = leafIds.apply(root);
        return source != null
                && bossMaterials(source).equals(expected)
                && source.stream().allMatch(id -> GameData.getItemDataMap().containsKey(id));
    }

    static int matchRoot(
            Map<String, Integer> roots,
            Map<Integer, Set<Integer>> leaves,
            Set<Integer> advertisedItems) {
        if (leaves == null) return 0;
        return matchRoot(roots, leaves::get, advertisedItems);
    }

    private static int matchRoot(
            Map<String, Integer> roots,
            IntFunction<Set<Integer>> leafIds,
            Set<Integer> advertisedItems) {
        if (roots == null || bossIdentity(advertisedItems) == 0) return 0;
        Set<Integer> expected = bossMaterials(advertisedItems);
        int selected = 0;
        for (int candidate : roots.values()) {
            if (!matches(candidate, leafIds, expected)) continue;
            if (selected != 0 && selected != candidate) return 0;
            selected = candidate;
        }
        return selected;
    }

    private static Set<Integer> bossMaterials(Set<Integer> ids) {
        return ids.stream()
                .filter(id -> id >= 113000 && id < 114000)
                .collect(Collectors.toUnmodifiableSet());
    }
}
