package emu.grasscutter.game.quest;

import static java.util.Map.entry;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.quest.enums.*;
import emu.grasscutter.game.world.Scene;
import java.util.Arrays;
import java.util.Map;

/**
 * These world quests rely on a dynamic group and may remove it in a later finish action,
 * but have no begin action that loads it. Each route was checked against the scene's block
 * index and the group's progress signal or talk actor. Never infer a group from the signal's spelling.
 */
public final class WorldQuestGroups {
    private WorldQuestGroups() {}

    private record Route(int main, int order, int scene, int group, String signal, Cleanup cleanup) {
        Route(int main, int order, int scene, int group, String signal) {
            this(main, order, scene, group, signal, null);
        }
    }

    /** Review separately when the group is retired alongside other actions or in a later step. */
    private record Cleanup(int previous, int step, int flag, int count, int guide, boolean hidden,
            int talkId) {
        boolean accepts(QuestData data, Route route) {
            if (data.isHidden() != hidden || data.isFinishParent() || prerequisite(data) != previous
                    || (data.getGuide() == null ? 0 : data.getGuide().getGuideScene()) != guide)
                return false;
            var goal = data.getFinishCond().getFirst();
            if (goal == null || goal.getCount() != count) return false;
            if (talkId > 0) {
                if (goal.getType() != QuestContent.QUEST_CONTENT_COMPLETE_TALK
                        || !Arrays.equals(goal.getParam(), new int[] {talkId, 0})) return false;
            } else if (goal.getType() != QuestContent.QUEST_CONTENT_LUA_NOTIFY
                    || !route.signal.equals(goal.getParamStr())
                    || !Arrays.equals(goal.getParam(), new int[] {0, 0})) return false;
            if (step == 0) {
                // The reviewed temporary groups have no scripted registration or teardown.
                for (var action : data.getFinishExec()) {
                    if (action == null || action.getType() == null || action.getParam() == null) return false;
                    for (var arg : action.getParam())
                        if (arg != null && arg.contains(Integer.toString(route.group))) return false;
                }
                return true;
            }
            return step == data.getId() ? removes(data, route.group) : data.getFinishExec().isEmpty();
        }

        // The same group may be removed alongside an item action or unrelated group teardown.
        private boolean removes(QuestData data, int group) {
            if (data.getFinishExec() == null) return false;
            String id = Integer.toString(group);
            String[] expected = flag < 0 ? new String[] {id} : new String[] {id, Integer.toString(flag)};
            boolean found = false;
            for (var action : data.getFinishExec()) {
                if (action == null || action.getType() == null) return false;
                if (action.getType() != QuestExec.QUEST_EXEC_UNREGISTER_DYNAMIC_GROUP) continue;
                var args = action.getParam();
                if (args == null || args.length == 0 || args[0] == null || args[0].contains(",")) return false;
                if (!id.equals(args[0].trim())) continue;
                if (found || !Arrays.equals(expected, args)) return false;
                found = true;
            }
            return found;
        }

        boolean reachable(GameQuest active, Route route) {
            var parent = active.getMainQuest();
            if (previous > 0) {
                var prior = parent.getChildQuestById(previous);
                if (prior == null || prior.getState() != QuestState.QUEST_STATE_FINISHED) return false;
            }
            if (step == 0 || step == active.getSubQuestId()) return true;
            var next = parent.getChildQuestById(step);
            if (next == null || next.getQuestData() == null || !removes(next.getQuestData(), route.group))
                return false;
            // Follow only explicit, contiguous finished-state links. Never assume ID order.
            for (int i = 0; i < parent.getChildQuests().size(); i++) {
                if (next == null || next.getState() != QuestState.QUEST_STATE_UNSTARTED) return false;
                var row = next.getQuestData();
                if (row == null || row.getMainId() != route.main || row.getOrder() <= route.order
                        || row.getId() != next.getSubQuestId()) return false;
                next = parent.getChildQuestById(prerequisite(row));
                if (next == null || next.getQuestData() == null
                        || next.getQuestData().getOrder() != row.getOrder() - 1) return false;
                if (next == active) return true;
            }
            return false;
        }
    }

    private static int prerequisite(QuestData data) {
        var conditions = data.getAcceptCond();
        if (conditions == null || conditions.size() != 1
                || data.getAcceptCondComb() != LogicType.LOGIC_NONE) return -1;
        var gate = conditions.getFirst();
        if (gate == null || gate.getType() != QuestCond.QUEST_COND_STATE_EQUAL) return -1;
        int[] values = gate.getParam();
        return values != null && values.length == 2 && values[1] == QuestState.QUEST_STATE_FINISHED.getValue()
                ? values[0] : -1;
    }

    private static final Map<Integer, Route> ROUTES = Map.ofEntries(
            entry(4112005, new Route(41120, 7, 3, 133003604, "133003604")),
            entry(4112207, new Route(41122, 10, 3, 133003608, "133003608")),
            entry(7103725, new Route(71037, 14, 6, 166001522, "166001522")),
            entry(7104110, new Route(71041, 11, 6, 166001084, "166001084")),
            entry(7104505, new Route(71045, 8, 6, 166001059, "166001059")),
            entry(7105105, new Route(71051, 4, 6, 166001071, "166001071")),
            entry(7106303, new Route(71063, 3, 3, 133106430, "7106303finish")),
            entry(7217002, new Route(72170, 3, 3, 133212194, "13321219401")),
            entry(7217101, new Route(72171, 1, 3, 133220215, "13322021501")),
            entry(7223206, new Route(72232, 6, 3, 133212596, "7223206")),
            entry(7227619, new Route(72276, 5, 7, 177001001, "7227619")),
            entry(7270101, new Route(72701, 1, 3, 133220250, "133220250")),
            entry(7270201, new Route(72702, 1, 3, 133220155, "133220155")),
            entry(7270501, new Route(72705, 1, 3, 133220251, "133220251")),
            entry(7270601, new Route(72706, 1, 3, 133213051, "133213051")),
            entry(7270701, new Route(72707, 1, 3, 133213192, "133213192")),
            entry(7270801, new Route(72708, 1, 3, 133213196, "133213196")),
            entry(7270901, new Route(72709, 1, 3, 133212198, "133212198")),
            entry(7271001, new Route(72710, 1, 3, 133212199, "133212199")),
            entry(7305502, new Route(73055, 2, 3, 133308008, "WQ7305502")),
            entry(7310408, new Route(73104, 10, 3, 133304147, "Q7310408")),
            entry(7310902, new Route(73109, 2, 3, 133302225, "Q7310902")),
            entry(7328205, new Route(73282, 5, 3, 133307093, "Q7328205")),
            entry(7366301, new Route(73663, 1, 3, 133302212, "133302212")),
            entry(7366401, new Route(73664, 1, 3, 133302213, "133302213")),
            entry(7366501, new Route(73665, 1, 3, 133304192, "133304192")),
            entry(7366601, new Route(73666, 1, 3, 133304193, "133304193")),
            entry(7366701, new Route(73667, 1, 3, 133304194, "133304194")),
            entry(7366801, new Route(73668, 1, 3, 133303239, "133303239")),
            entry(7366901, new Route(73669, 1, 3, 133303258, "133303258")),
            entry(7367001, new Route(73670, 1, 3, 133303264, "133303264")),
            entry(7367101, new Route(73671, 1, 3, 133301212, "133301212")),
            entry(7367201, new Route(73672, 1, 3, 133301213, "133301213")),
            entry(7380101, new Route(73801, 1, 3, 133304233, "7380101_open")),
            entry(7380107, new Route(73801, 7, 3, 133304235, "7380101")),
            entry(7902103, new Route(79021, 5, 9, 199002008, "7902103finished")),
            entry(7902104, new Route(79021, 6, 9, 199002012, "7902104finished")),
            entry(7902109, new Route(79021, 11, 9, 199002014, "7902109finished")),
            entry(7902110, new Route(79021, 12, 9, 199002015, "7902110finished")),
            entry(7902115, new Route(79021, 18, 9, 199001016, "7902115finished")),
            entry(7902116, new Route(79021, 19, 9, 199001050, "7902116finished")),
            entry(7902121, new Route(79021, 2, 9, 199002046, "7902121finished")),
            entry(4134306, new Route(41343, 7, 3, 133107948, "13310794801",
                    new Cleanup(4134305, 4134306, -1, 1, 3, false, 0))),
            entry(4142104, new Route(41421, 4, 3, 133002941, "133002941",
                    new Cleanup(4142103, 4142104, -1, 1, 3, false, 0))),
            entry(7001102, new Route(70011, 2, 3, 133003798, "133003798",
                    new Cleanup(7001101, 7001103, -1, 0, 3, false, 0))),
            entry(7001302, new Route(70013, 2, 3, 133001605, "133001605",
                    new Cleanup(7001301, 7001303, -1, 0, 3, false, 0))),
            entry(7001402, new Route(70014, 2, 3, 133002494, "133002494",
                    new Cleanup(7001401, 7001403, -1, 0, 3, false, 0))),
            entry(7001602, new Route(70016, 2, 3, 133002495, "133002495",
                    new Cleanup(7001601, 7001603, -1, 0, 3, false, 0))),
            entry(7002002, new Route(70020, 2, 3, 133104174, "133104174",
                    new Cleanup(7002001, 7002003, -1, 0, 3, false, 0))),
            entry(7002202, new Route(70022, 2, 3, 133106407, "133106407",
                    new Cleanup(7002201, 7002203, -1, 0, 3, false, 0))),
            entry(7051402, new Route(70514, 2, 3, 133003070, "7051402",
                    new Cleanup(7051401, 7051403, -1, 1, 3, false, 0))),
            entry(7104301, new Route(71043, 1, 6, 166001046, "166001046",
                    new Cleanup(0, 7104304, 1, 1, 6, false, 0))),
            entry(7104311, new Route(71043, 13, 6, 166001050, "166001050",
                    new Cleanup(7104315, 7104311, 0, 1, 6, false, 0))),
            entry(7104502, new Route(71045, 2, 6, 166001085, "166001085",
                    new Cleanup(7104501, 7104502, 0, 1, 6, false, 0))),
            entry(7104504, new Route(71045, 4, 6, 166001177, "166001177",
                    new Cleanup(7104503, 7104504, 1, 1, 6, false, 0))),
            entry(7104528, new Route(71045, 7, 6, 166001587, "166001587",
                    new Cleanup(7104522, 7104528, 1, 1, 6, false, 0))),
            entry(7105102, new Route(71051, 3, 6, 166001069, "166001069",
                    new Cleanup(7105101, 7105102, 0, 1, 6, false, 0))),
            entry(7105103, new Route(71051, 5, 6, 166001070, "166001070",
                    new Cleanup(7105105, 7105103, 1, 1, 6, false, 0))),
            entry(7105401, new Route(71054, 1, 3, 133106415, "7105401finish",
                    new Cleanup(0, 7105401, 0, 1, 0, true, 0))),
            entry(7105803, new Route(71058, 3, 6, 166001098, "166001098",
                    new Cleanup(7105802, 7105803, 1, 1, 6, false, 0))),
            entry(7181002, new Route(71810, 2, 3, 133104916, "1331049161",
                    new Cleanup(7181001, 7181009, -1, 1, 3, false, 0))),
            entry(7223203, new Route(72232, 3, 3, 133212594, "7223203",
                    new Cleanup(7223202, 7223203, 0, 1, 0, false, 0))),
            entry(7280403, new Route(72804, 2, 3, 133221005, "1332210052",
                    new Cleanup(7280401, 7280404, -1, 1, 3, false, 0))),
            entry(7280903, new Route(72809, 3, 3, 133209039, "72809_DIAOCHAYINGDI",
                    new Cleanup(7280902, 7280903, 1, 3, 3, false, 0))),
            entry(7318501, new Route(73185, 2, 3, 133303367, "7318501_finish",
                    new Cleanup(7318511, 7318510, 1, 1, 3, false, 0))),
            entry(7367603, new Route(73676, 3, 3, 133303346, "7367603",
                    new Cleanup(7367602, 7367604, 1, 1, 3, false, 0))),
            entry(7367605, new Route(73676, 4, 3, 133303655, "7367605",
                    new Cleanup(7367603, 7367605, 0, 1, 3, false, 0))),
            entry(7380010, new Route(73800, 10, 3, 133302174, "7380010",
                    new Cleanup(7380009, 7380013, -1, 1, 3, false, 0))),
            entry(7902113, new Route(79021, 15, 9, 199002017, "7902113finished",
                    new Cleanup(7902112, 7902113, -1, 1, 9, false, 0))),
            entry(7902402, new Route(79024, 2, 9, 199002180, "7902402",
                    new Cleanup(7902401, 7902402, 1, 1, 9, false, 0))),
            entry(7104109, new Route(71041, 10, 6, 166001188, "",
                    new Cleanup(7104102, 7104109, 1, 0, 6, false, 7104103))),
            entry(7103710, new Route(71037, 15, 6, 166001014, "166001014",
                    new Cleanup(7103725, 0, -1, 1, 6, false, 0))),
            entry(7103712, new Route(71037, 17, 6, 166001020, "166001020",
                    new Cleanup(7103711, 0, -1, 1, 6, false, 0))),
            entry(7103715, new Route(71037, 23, 6, 166001019, "166001019",
                    new Cleanup(7103722, 0, -1, 1, 6, false, 0))),
            entry(7104002, new Route(71040, 4, 6, 166001021, "166001021",
                    new Cleanup(7104009, 0, -1, 1, 6, false, 0))),
            entry(7104003, new Route(71040, 5, 6, 166001022, "166001022",
                    new Cleanup(7104002, 0, -1, 1, 6, false, 0))),
            entry(7104010, new Route(71040, 1, 6, 166001218, "166001218",
                    new Cleanup(0, 0, -1, 1, 6, false, 0))),
            entry(7104101, new Route(71041, 8, 6, 166001025, "166001025",
                    new Cleanup(7104107, 0, -1, 1, 6, false, 0))),
            entry(7104103, new Route(71041, 2, 6, 166001027, "166001027",
                    new Cleanup(0, 0, -1, 1, 6, false, 0))),
            entry(7104313, new Route(71043, 15, 6, 166001051, "166001051",
                    new Cleanup(7104312, 0, -1, 1, 6, false, 0))),
            entry(7104318, new Route(71043, 7, 6, 166001175, "166001047",
                    new Cleanup(7104304, 0, -1, 1, 6, false, 0))),
            entry(7104525, new Route(71045, 19, 6, 166001244, "166001244",
                    new Cleanup(7104527, 0, -1, 1, 6, false, 0))),
            entry(7105805, new Route(71058, 5, 6, 166001209, "166001209",
                    new Cleanup(7105804, 0, -1, 1, 6, false, 0))),
            entry(7216439, new Route(72164, 2, 3, 133217127, "7216439",
                    new Cleanup(7216438, 0, -1, 4, 3, false, 0))),
            entry(7221106, new Route(72211, 7, 3, 133217122, "7221106",
                    new Cleanup(7221105, 0, -1, 1, 3, false, 0))),
            entry(7221109, new Route(72211, 8, 3, 133217230, "7221109",
                    new Cleanup(7221106, 0, -1, 1, 3, false, 0))));

    public static void onSceneEntered(Player player, Scene scene) {
        if (!QuestManager.isQuestingActive() || scene == null || player == null
                || player.getScene() != scene || player != scene.getHost()) return;
        var manager = player.getQuestManager();
        ROUTES.forEach((id, route) -> {
            if (route.scene != scene.getId()) return;
            var parent = manager.getMainQuestById(route.main);
            if (parent == null || parent.isFinished()) return;
            var child = parent.getChildQuestById(id);
            if (child != null) onStart(child);
        });
    }

    static void onStart(GameQuest quest) {
        var route = ROUTES.get(quest.getSubQuestId());
        if (route == null || quest.getState() != QuestState.QUEST_STATE_UNFINISHED
                || !QuestManager.isQuestingActive()) return;
        var owner = quest.getOwner();
        var scene = owner == null ? null : owner.getScene();
        if (scene == null || scene.getId() != route.scene || owner != scene.getHost()) return;
        var scripts = scene.getScriptManager();
        if (scripts.isDestroyed()) return;
        // Run on the scene scheduler, including when initialization finishes on another thread.
        Runnable enqueue = () -> scene.getScheduler().scheduleDelayedTask(
                () -> activate(scene, quest, route), 1);
        if (scripts.isInit()) enqueue.run();
        else scripts.whenInitialized(ready -> {
            if (ready) enqueue.run();
        });
    }

    static boolean matches(QuestData data) {
        if (data == null) return false;
        var route = ROUTES.get(data.getId());
        if (route == null || data.getMainId() != route.main || data.getOrder() != route.order
                || data.getBeginExec() == null || !data.getBeginExec().isEmpty()
                || data.getFailExec() == null || !data.getFailExec().isEmpty()
                || data.getFailCond() == null || !data.getFailCond().isEmpty()
                || data.getFinishCondComb() != LogicType.LOGIC_NONE
                || data.getFinishCond() == null || data.getFinishCond().size() != 1
                || data.getFinishExec() == null) return false;
        if (route.cleanup != null) return route.cleanup.accepts(data, route);
        if (data.getGuide() == null || data.getGuide().getGuideScene() != route.scene
                || data.getFinishExec().size() != 1) return false;
        var goal = data.getFinishCond().getFirst();
        var action = data.getFinishExec().getFirst();
        if (goal == null || goal.getType() != QuestContent.QUEST_CONTENT_LUA_NOTIFY
                || !route.signal.equals(goal.getParamStr()) || goal.getCount() != 1
                || !Arrays.equals(goal.getParam(), new int[] {0, 0})
                || action == null || action.getType() != QuestExec.QUEST_EXEC_UNREGISTER_DYNAMIC_GROUP)
            return false;
        String group = Integer.toString(route.group);
        return Arrays.equals(action.getParam(), new String[] {group})
                || Arrays.equals(action.getParam(), new String[] {group, "0"});
    }

    static boolean canLoad(GameQuest quest) {
        if (quest == null || quest.getState() != QuestState.QUEST_STATE_UNFINISHED
                || !matches(quest.getQuestData()) || quest.getSubQuestId() != quest.getQuestData().getId())
            return false;
        var route = ROUTES.get(quest.getSubQuestId());
        return route.cleanup == null || route.cleanup.reachable(quest, route);
    }

    private static void activate(Scene scene, GameQuest quest, Route route) {
        var scripts = scene.getScriptManager();
        var parent = quest.getMainQuest();
        var owner = scene.getHost();
        if (!QuestManager.isQuestingActive() || !scripts.isInit() || scripts.isDestroyed()
                || owner == null || owner.getScene() != scene || !scene.getPlayers().contains(owner)
                || parent == null || parent.getOwner() != owner || parent.isFinished()
                || parent.getState() != ParentQuestState.PARENT_QUEST_STATE_NONE
                || owner.getQuestManager().getMainQuestById(route.main) != parent
                || parent.getChildQuestById(quest.getSubQuestId()) != quest
                || !canLoad(quest)) return;
        var definition = GameData.getMainQuestDataMap().get(route.main);
        if (definition == null || definition.getType() != QuestType.WQ) return;
        if (scene.getLoadedGroups().stream().anyMatch(g -> g.id == route.group)) return;
        // Each entrant can restore a suite. A pending guest restore must also take priority.
        for (var member : scene.getPlayers()) {
            var manager = member.getQuestManager();
            if (manager != null && manager.getSceneGroupSuite(route.scene).stream()
                    .anyMatch(s -> s.getGroup() == route.group)) return;
        }

        // getGroupById can load a group as a side effect. Check its metadata first.
        for (var block : scripts.getBlocks().values()) {
            scene.loadBlock(block);
            if (block.groups == null) continue;
            var group = block.groups.get(route.group);
            if (group == null) continue;
            if (group.dynamic_load && group.id == route.group) {
                // The active step owns this load. Avoid saving a synthetic suite that could reset
                // a partially completed fight or outlive a rewind.
                if (route.cleanup != null && route.cleanup.step == 0) {
                    scene.getTemporaryQuestGroups().load(scene, group, quest);
                } else {
                    scene.loadDynamicGroup(route.group);
                }
            }
            return;
        }
    }
}
