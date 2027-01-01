package emu.grasscutter.scripts.data;

import java.util.*;
import org.luaj.vm2.*;

/** Read the alternate flow representation only when the group has no ordinary suites. */
final class FlowSuiteReader {
    private FlowSuiteReader() {}

    static List<SceneSuite> read(SceneGroup group, LuaValue raw) {
        var init = group.init_config;
        if (init == null || init.io_type != 1 || init.suite <= 0 || !(raw instanceof LuaTable disk))
            return List.of();
        int size = disk.keyCount();
        if (init.suite > size) return List.of();
        var result = new ArrayList<SceneSuite>(size);
        // Reject the entire table on a bad row. Skipping one would renumber later Lua calls.
        for (int i = 1; i <= size; i++) {
            if (!(disk.rawget(i) instanceof LuaTable row)) return List.of();
            var suite = parse(group, row);
            if (suite == null) return List.of();
            result.add(suite);
        }
        return List.copyOf(result);
    }

    private static boolean integer(LuaValue value) {
        return value.type() == LuaValue.TNUMBER && value.todouble() == value.toint();
    }

    private static List<Integer> members(LuaValue raw, Map<Integer, ?> definitions) {
        if (!(raw instanceof LuaTable values)) return null;
        var ids = new LinkedHashSet<Integer>();
        int size = values.keyCount();
        for (int i = 1; i <= size; i++) {
            var entry = values.rawget(i);
            var id = entry.istable() ? entry.rawget("config_id") : entry;
            if (!integer(id) || id.toint() <= 0 || !definitions.containsKey(id.toint())
                    || !ids.add(id.toint())) return null;
        }
        return List.copyOf(ids);
    }

    private static SceneSuite parse(SceneGroup group, LuaTable row) {
        var result = new SceneSuite();
        result.monsters = members(row.rawget("monsters"), group.monsters);
        result.flowNpcIds = members(row.rawget("npcs"), group.npcs);
        result.regions = members(row.rawget("regions"), group.regions);
        if (result.monsters == null || result.flowNpcIds == null || result.regions == null) return null;

        if (!(row.rawget("gadgets") instanceof LuaTable gadgets)
                || !(row.rawget("triggers") instanceof LuaTable triggers)
                || !(row.rawget("variables") instanceof LuaTable variables)) return null;
        var states = new LinkedHashMap<Integer, Integer>();
        int size = gadgets.keyCount();
        for (int i = 1; i <= size; i++) {
            if (!(gadgets.rawget(i) instanceof LuaTable gadget)) return null;
            var id = gadget.rawget("config_id");
            var state = gadget.rawget("state");
            if (!integer(id) || id.toint() <= 0 || !group.gadgets.containsKey(id.toint())
                    || !integer(state) || state.toint() < 0
                    || states.putIfAbsent(id.toint(), state.toint()) != null) return null;
        }
        var names = new LinkedHashSet<String>();
        size = triggers.keyCount();
        for (int i = 1; i <= size; i++) {
            var name = triggers.rawget(i);
            if (name.type() != LuaValue.TSTRING || !group.triggers.containsKey(name.tojstring())
                    || !names.add(name.tojstring())) return null;
        }
        var initial = new LinkedHashMap<String, Integer>();
        size = variables.keyCount();
        for (int i = 1; i <= size; i++) {
            if (!(variables.rawget(i) instanceof LuaTable variable)) return null;
            var name = variable.rawget("name");
            var value = variable.rawget("value");
            if (name.type() != LuaValue.TSTRING || name.tojstring().isBlank() || !integer(value)
                    || initial.putIfAbsent(name.tojstring(), value.toint()) != null) return null;
        }
        result.gadgets = List.copyOf(states.keySet());
        result.triggers = List.copyOf(names);
        result.flowGadgetStates = Map.copyOf(states);
        result.flowVariables = Map.copyOf(initial);
        return result;
    }
}
