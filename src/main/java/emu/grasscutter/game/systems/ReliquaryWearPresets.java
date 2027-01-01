package emu.grasscutter.game.systems;

import static emu.grasscutter.game.systems.ReliquarySystem.require;

import com.google.gson.*;
import com.google.gson.reflect.TypeToken;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.game.systems.ReliquaryState.Wear;
import emu.grasscutter.utils.FileUtils;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Optional Fast Equip presets. Never consulted by login, normal reads, saves or deletions. */
final class ReliquaryWearPresets {
    private static final String RESOURCE = "ReliquaryWearDefaults.json";
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private static final TypeToken<Map<String, List<Preset>>> TYPE = new TypeToken<>() {};

    private ReliquaryWearPresets() {}

    // Boxed fields keep missing values distinct from valid zeroes in an external preset.
    private record Preset(
            Integer avatarId, Integer element, Integer index, Boolean all,
            List<Integer> sets, List<Integer> main, List<Integer> append,
            Map<Integer, Integer> mainBySlot) {
        Wear toWear() {
            var w = new Wear();
            w.avatarId = Objects.requireNonNull(avatarId);
            w.element = Objects.requireNonNull(element);
            w.index = Objects.requireNonNull(index);
            w.all = Objects.requireNonNull(all);
            w.sets = List.copyOf(sets);
            w.main = List.copyOf(main);
            w.append = List.copyOf(append);
            w.mainBySlot = Map.copyOf(mainBySlot);
            return w;
        }
    }

    static Path overridePath() {
        return FileUtils.getDataUserPath(RESOURCE);
    }

    static List<Wear> load(Path override, int avatar, int element) {
        try (var input = Files.notExists(override)
                ? ReliquaryWearPresets.class.getResourceAsStream("/" + RESOURCE)
                : Files.newInputStream(override)) {
            if (input == null) return List.of();
            var data = JSON.fromJson(new InputStreamReader(input, StandardCharsets.UTF_8), TYPE);
            if (data == null) return List.of();
            var rows = data.get(avatar + ":" + element);
            if (rows == null || rows.isEmpty()) return List.of();
            require(rows.size() <= 2);
            var result = new ArrayList<Wear>();
            for (var row : rows) {
                var w = row.toWear();
                require(w.avatarId == avatar && w.element == element && w.index == result.size());
                require(!w.sets.isEmpty() && w.sets.size() <= 2 && !w.main.isEmpty()
                        && w.mainBySlot.size() == 3);
                var proto = w.proto();
                ReliquarySystem.validateWear(proto);
                result.add(Wear.from(proto));
            }
            return result;
        } catch (IOException | JsonParseException | IllegalArgumentException | NullPointerException e) {
            Grasscutter.getLogger().warn("Invalid Fast Equip presets for avatar {} element {}", avatar, element);
            return List.of();
        }
    }
}
