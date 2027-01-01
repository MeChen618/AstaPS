package emu.grasscutter.game.quest.exec;

import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.quest.GameQuest;
import emu.grasscutter.game.quest.QuestValueExec;
import emu.grasscutter.game.quest.enums.QuestExec;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.game.quest.handlers.QuestExecHandler;
import emu.grasscutter.game.world.SceneGroupInstance;
import emu.grasscutter.scripts.SceneScriptManager;
import java.util.*;

/** Apply an authored finish action to the host's loaded world-quest stages. */
@QuestValueExec(QuestExec.QUEST_EXEC_REFRESH_WORLD_QUEST_FLOW_GROUP_SUITE)
public final class ExecRefreshWorldQuestFlowGroupSuite extends QuestExecHandler {
    @Override
    public boolean execute(GameQuest quest, QuestData.QuestExecParam action, String... params) {
        var stages = parse(params);
        if (stages.isEmpty() || quest == null || quest.getMainQuest() == null
                || quest.getQuestData() == null || quest.getState() != QuestState.QUEST_STATE_FINISHED)
            return false;
        var player = quest.getOwner();
        var scene = player == null ? null : player.getScene();
        if (scene == null || scene.getSceneType() != SceneType.SCENE_WORLD || scene.getHost() != player
                || !matchesGuide(quest, scene.getId())) return false;
        var scripts = scene.getScriptManager();
        if (scripts.isDestroyed()) return false;
        int entry = player.getEnterSceneToken();
        if (scripts.isInit()) return apply(quest, scripts, entry, stages);
        scripts.whenInitialized(ready -> {
            // Scene.onTick runs the scheduler before checkGroups. Give visibility one full
            // pass after metadata initialization before validating the loaded instances.
            if (ready) scene.getScheduler().scheduleDelayedTask(
                    () -> apply(quest, scripts, entry, stages), 2);
        });
        return true;
    }

    private static boolean matchesGuide(GameQuest quest, int sceneId) {
        // A guide is optional navigation data. Ownership of the actual loaded groups,
        // their parent quest and the stage indices are still required in apply().
        var guide = quest.getQuestData().getGuide();
        return guide == null || guide.getGuideScene() == 0 || guide.getGuideScene() == sceneId;
    }

    static Map<Integer, Integer> parse(String... params) {
        if (params == null || params.length != 1 || params[0] == null) return Map.of();
        var stages = new LinkedHashMap<Integer, Integer>();
        for (String row : params[0].split(";", -1)) {
            var pair = row.split(",", -1);
            if (pair.length != 2) return Map.of();
            try {
                int group = Integer.parseInt(pair[0].trim());
                int suite = Integer.parseInt(pair[1].trim());
                if (group <= 0 || suite <= 0 || stages.putIfAbsent(group, suite) != null)
                    return Map.of();
            } catch (NumberFormatException malformed) {
                return Map.of();
            }
        }
        return stages;
    }

    private static boolean apply(GameQuest quest, SceneScriptManager scripts, int entry,
            Map<Integer, Integer> stages) {
        var owner = quest.getOwner();
        var scene = scripts.getScene();
        if (owner == null || owner.getScene() != scene || scene.getHost() != owner
                || owner.getEnterSceneToken() != entry || scripts.isDestroyed() || !scripts.isInit()
                || quest.getState() != QuestState.QUEST_STATE_FINISHED
                || !matchesGuide(quest, scene.getId())
                || owner.getQuestManager().getMainQuestById(quest.getMainQuestId()) != quest.getMainQuest()
                || quest.getMainQuest().getChildQuestById(quest.getSubQuestId()) != quest)
            return false;

        // Resolve all pairs without loading a group. An unsupported target cannot reset a valid one.
        var resolved = new LinkedHashMap<SceneGroupInstance, Integer>();
        for (var target : stages.entrySet()) {
            var instance = scripts.getGroupInstanceById(target.getKey());
            var group = instance == null ? null : instance.getLuaGroup();
            if (group == null || group.id != target.getKey() || !group.isFlow() || group.init_config == null
                    || group.init_config.sub_flow_type != 1 || group.init_config.father_quest <= 0
                    || group.init_config.father_quest != quest.getMainQuestId()
                    || group.getSuiteByIndex(target.getValue()) == null) return false;
            resolved.put(instance, target.getValue());
        }
        for (var target : resolved.entrySet()) {
            var instance = target.getKey();
            int suite = target.getValue();
            if (instance.getActiveSuiteId() == suite) continue;
            if (scripts.getGroupInstanceById(instance.getGroupId()) != instance
                    || !scripts.refreshGroupSuite(instance.getGroupId(), suite)
                    || instance.getActiveSuiteId() != suite) return false;
            scripts.saveFlowState(instance);
        }
        return true;
    }
}
