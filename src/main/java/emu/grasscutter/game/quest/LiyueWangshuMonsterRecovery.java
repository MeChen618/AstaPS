package emu.grasscutter.game.quest;

import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.quest.enums.ParentQuestState;
import emu.grasscutter.game.quest.enums.QuestContent;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.game.world.Scene;

/** Restore MQ1003 100314's hunter stage: suite 2 while the fight is pending, suite 3 after it is cleared. */
public final class LiyueWangshuMonsterRecovery {
    private static final int MAIN_QUEST = 1003;
    private static final int HUNTER_QUEST = 100314;
    private static final int SCENE_ID = 3;
    private static final int GROUP_ID = 133104424;
    static final int MONSTER_SUITE = 2;
    static final int CLEARED_SUITE = 3;

    private LiyueWangshuMonsterRecovery() {}

    static boolean isHunterStage(GameQuest quest) {
        if (quest == null
                || quest.getMainQuestId() != MAIN_QUEST
                || quest.getSubQuestId() != HUNTER_QUEST) return false;
        var data = quest.getQuestData();
        if (data == null || data.getMainId() != MAIN_QUEST) return false;
        var finish = data.getFinishCond();
        if (finish == null || finish.size() != 1) return false;
        var goal = finish.get(0);
        if (goal == null || goal.getType() != QuestContent.QUEST_CONTENT_CLEAR_GROUP_MONSTER)
            return false;
        var param = goal.getParam();
        return param != null && param.length > 0 && param[0] == GROUP_ID;
    }

    static int suiteFor(GameMainQuest main) {
        if (main == null
                || main.getParentQuestId() != MAIN_QUEST
                || main.isFinished()
                || main.getState() != ParentQuestState.PARENT_QUEST_STATE_NONE) return 0;
        var quest = main.getChildQuestById(HUNTER_QUEST);
        if (quest == null || !isHunterStage(quest)) return 0;
        var state = quest.getState();
        if (state == null) return 0;
        return switch (state) {
            case QUEST_STATE_UNFINISHED -> MONSTER_SUITE;
            case QUEST_STATE_FINISHED -> CLEARED_SUITE;
            default -> 0;
        };
    }

    static void ensure(GameQuest quest) {
        if (!QuestManager.isQuestingActive()
                || !isHunterStage(quest)
                || quest.getState() != QuestState.QUEST_STATE_UNFINISHED
                || quest.getMainQuest() == null
                || quest.getMainQuest().isFinished()
                || quest.getMainQuest().getState() != ParentQuestState.PARENT_QUEST_STATE_NONE)
            return;
        var player = quest.getOwner();
        if (player == null || player.getWorld() == null) return;
        var scene = player.getWorld().getSceneById(SCENE_ID);
        if (scene == null || player.getScene() != scene) return;
        syncWhenReady(player, scene, quest, MONSTER_SUITE);
    }

    public static void onSceneLoaded(Player player) {
        if (player == null || !QuestManager.isQuestingActive()) return;
        var scene = player.getScene();
        if (scene == null
                || scene.getId() != SCENE_ID
                || scene.getWorld() == null
                || scene.getWorld().getHost() != player) return;
        var main = player.getQuestManager().getMainQuestById(MAIN_QUEST);
        int suite = suiteFor(main);
        if (suite <= 0) return;
        var quest = main.getChildQuestById(HUNTER_QUEST);
        if (quest == null) return;
        syncWhenReady(player, scene, quest, suite);
    }

    private static void syncWhenReady(Player player, Scene scene, GameQuest quest, int suite) {
        var scripts = scene.getScriptManager();
        if (scripts == null || scripts.isDestroyed()) return;
        Runnable enqueue =
                () ->
                        scene.getScheduler()
                                .scheduleDelayedTask(
                                        () -> applyIfStillNeeded(player, scene, quest, suite), 1);
        Runnable whenFinished = () -> scene.runWhenFinished(enqueue);
        if (scripts.isInit()) whenFinished.run();
        else scripts.whenInitialized(ready -> {
            if (ready) whenFinished.run();
        });
    }

    private static void applyIfStillNeeded(
            Player player, Scene scene, GameQuest quest, int suite) {
        var scripts = scene.getScriptManager();
        if (scripts == null
                || scripts.isDestroyed()
                || !scripts.isInit()
                || player.getWorld() == null
                || player.getWorld() != scene.getWorld()
                || player.getWorld().getSceneById(SCENE_ID) != scene
                || player.getScene() != scene) return;
        var main = quest.getMainQuest();
        if (main == null
                || main.getOwner() != player
                || main.getParentQuestId() != MAIN_QUEST
                || main.isFinished()
                || main.getState() != ParentQuestState.PARENT_QUEST_STATE_NONE
                || main.getChildQuestById(HUNTER_QUEST) != quest
                || suiteFor(main) != suite) return;
        var instance = scripts.getGroupInstanceById(GROUP_ID);
        if (instance == null || instance.getActiveSuiteId() == suite) return;
        var group = instance.getLuaGroup();
        if (group == null) return;
        boolean wasPinned = group.dontUnload;
        group.dontUnload = true;
        boolean reached = false;
        try {
            reached = scripts.refreshGroupSuite(GROUP_ID, suite, quest)
                    && instance.getActiveSuiteId() == suite;
        } finally {
            group.dontUnload = wasPinned || reached;
        }
    }
}
