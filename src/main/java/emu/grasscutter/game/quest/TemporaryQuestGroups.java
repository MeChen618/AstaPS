package emu.grasscutter.game.quest;

import emu.grasscutter.data.GameData;
import emu.grasscutter.game.quest.enums.ParentQuestState;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.game.world.Scene;
import emu.grasscutter.scripts.data.SceneGroup;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Per-scene ownership for reviewed steps that have no authored group removal. */
public final class TemporaryQuestGroups {
    private record Claim(SceneGroup group, int main, int step) {}

    private final Map<Integer, Claim> owned = new ConcurrentHashMap<>();

    void load(Scene scene, SceneGroup group, GameQuest quest) {
        if (!group.dynamic_load || group.dontUnload || activeChallenge(scene, group.id)
                || protectedGroup(scene, group.id)
                || scene.getLoadedGroups().stream().anyMatch(g -> g.id == group.id)) return;
        if (scene.loadDynamicGroup(group.id) > 0 && scene.getLoadedGroups().contains(group)) {
            owned.put(group.id, new Claim(group, quest.getMainQuestId(), quest.getSubQuestId()));
        }
    }

    /** Called on every unload, so a later independent load cannot inherit the old claim. */
    public void forget(int id) {
        owned.remove(id);
    }

    public void retireInactive(Scene scene) {
        if (owned.isEmpty() || scene.getScriptManager().isDestroyed()) return;
        var host = scene.getHost();
        if (host == null || host.getQuestManager() == null) return;
        owned.forEach((id, claim) -> {
            var parent = host.getQuestManager().getMainQuestById(claim.main);
            if (parent != null && !parent.isFinished()
                    && parent.getState() == ParentQuestState.PARENT_QUEST_STATE_NONE) {
                var current = parent.getChildQuestById(claim.step);
                if (current != null && current.getState() == QuestState.QUEST_STATE_UNFINISHED) return;
            }
            if (!scene.getLoadedGroups().contains(claim.group) || !claim.group.dynamic_load
                    || claim.group.dontUnload || protectedGroup(scene, id)) {
                owned.remove(id, claim);
                return;
            }
            // A live challenge can outlast its quest. Keep our claim and retry after it ends.
            if (activeChallenge(scene, id)) return;
            var manager = scene.getScriptManager();
            synchronized (manager) {
                // A completion can reach the quest queue before its Lua action has returned.
                if (manager.isExecutingScripts() || manager.isDestroyed()) return;
                if (owned.remove(id, claim)) scene.unregisterDynamicGroup(id);
            }
        });
    }

    private static boolean activeChallenge(Scene scene, int id) {
        var challenge = scene.getChallenge();
        return challenge != null && challenge.inProgress()
                && (challenge.getGroup() == null || challenge.getGroup().id == id);
    }

    private static boolean protectedGroup(Scene scene, int id) {
        for (var player : scene.getPlayers()) {
            var quests = player.getQuestManager();
            if (quests != null && quests.getSceneGroupSuite(scene.getId()).stream()
                    .anyMatch(s -> s.getGroup() == id)) return true;
            var commissions = player.getDailyTaskManager();
            if (commissions != null && commissions.getActiveGroupIds().contains(id)) return true;
        }
        var progress = scene.getHost().getProgressManager();
        if (progress != null) {
            for (var tag : GameData.getLevelTagDataMap().values()) {
                if (tag != null && (tag.getSceneId() <= 0 || tag.getSceneId() == scene.getId())
                        && tag.getLoadDynamicGroupList() != null
                        && tag.getLoadDynamicGroupList().contains(id)
                        && progress.isLevelTagActive(tag.getId())) return true;
            }
        }
        return false;
    }
}
