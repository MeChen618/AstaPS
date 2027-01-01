package emu.grasscutter.game.quest;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.config.ConfigGlobalCombat;
import emu.grasscutter.data.excels.world.LevelTagData;
import emu.grasscutter.data.excels.world.LevelTagGroupData;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.world.Scene;
import emu.grasscutter.game.world.TestWorld;
import emu.grasscutter.scripts.SceneScriptManager;
import emu.grasscutter.scripts.ScriptLib;
import emu.grasscutter.scripts.data.SceneGroup;
import emu.grasscutter.scripts.data.ScriptArgs;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.luaj.vm2.LuaTable;

@ExtendWith(ServerResourceFixture.class)
final class LevelTagLifecycleTest {
    private final Gson gson = new Gson();
    private final List<Integer> stopped = new ArrayList<>();
    private final List<Integer> removed = new ArrayList<>();
    private final List<ScriptArgs> events = new ArrayList<>();
    private final Map<Integer, LevelTagData> oldTags = new HashMap<>();
    private final ScriptLib lib = new ScriptLib();
    private ConfigGlobalCombat combat;
    private LevelTagGroupData previous;
    private TestWorld.TestPlayer host;
    private Scene scene;

    private void tag(int id, int sceneId, String groups) {
        var value = gson.fromJson("{ID:" + id + ",sceneId:" + sceneId
                + ",loadDynamicGroupList:" + groups + "}", LevelTagData.class);
        var old = GameData.getLevelTagDataMap().put(id, value);
        if (!oldTags.containsKey(id)) oldTags.put(id, old);
    }

    @BeforeEach
    void setup() throws Exception {
        combat = GameData.getConfigGlobalCombat();
        tag(991001, 3, "[41,42,43,44,45,46]");
        tag(991002, 3, "[42,47]");
        previous = GameData.getLevelTagGroupDataMap().put(991000, gson.fromJson(
                "{ID:991000,initialLevelTagIdList:[991001],"
                        + "levelTagGroupList:[{levelTagIdList:[991001,991002]}]}",
                LevelTagGroupData.class));
        host = new TestWorld.TestPlayer() {
            @Override public void save() {}
        };
        var config = Grasscutter.getConfig().server.game;
        boolean enabled = config.enableScriptInBigWorld;
        config.enableScriptInBigWorld = false;
        try {
            scene = new TestWorld.TestScene(TestWorld.create(host), 3, SceneType.SCENE_WORLD) {
                @Override public int loadDynamicGroup(int id) { return 1; }
                @Override public boolean unregisterDynamicGroup(int id) {
                    removed.add(id);
                    return true;
                }
            };
            var scripts = new SceneScriptManager(scene) {
                @Override public void unloadMonsterTides(int groupId) { stopped.add(groupId); }
                @Override public Future<?> callEvent(ScriptArgs args) {
                    events.add(args);
                    return CompletableFuture.completedFuture(null);
                }
            };
            var field = Scene.class.getDeclaredField("scriptManager");
            field.setAccessible(true);
            field.set(scene, scripts);
            lib.setSceneScriptManager(scripts);
            host.setScene(scene);
        } finally {
            config.enableScriptInBigWorld = enabled;
        }
    }

    @AfterEach
    void restore() {
        host.getQuestManager().flushPendingEvents();
        lib.removeSceneScriptManager();
        GameData.setConfigGlobalCombat(combat);
        if (previous == null) GameData.getLevelTagGroupDataMap().remove(991000);
        else GameData.getLevelTagGroupDataMap().put(991000, previous);
        oldTags.forEach((id, value) -> {
            if (value == null) GameData.getLevelTagDataMap().remove(id);
            else GameData.getLevelTagDataMap().put(id, value);
        });
    }

    private LuaTable query(int id) throws Exception {
        return (LuaTable) ScriptLib.class.getMethod("GetCurrentLevelTagVec", int.class).invoke(lib, id);
    }

    @Test
    void hostSeriesCanBeReadFromADifferentScene() throws Exception {
        tag(991001, 5, "[]");
        tag(991002, 5, "[]");
        assertEquals(991001, query(991000).get(1).toint());
        assertEquals(0, lib.ChangeToTargetLevelTag(991002));
        assertEquals(1, query(991000).length());
        assertEquals(991002, query(991000).get(1).toint());
        assertTrue(events.isEmpty());
        assertEquals(0, query(0).length());
    }

    @Test
    void switchingRetiresOnlyLoadedUnpinnedDynamicGroupsNotUsedElsewhere() {
        for (int id : List.of(41, 42, 43, 44, 45)) {
            var group = SceneGroup.of(id);
            group.dynamic_load = id != 43;
            group.dontUnload = id == 44;
            scene.getLoadedGroups().add(group);
        }
        var quest = new GameMainQuest(host, 991010);
        quest.getQuestGroupSuites().add(QuestGroupSuite.of().scene(3).group(45).suite(1).build());
        host.getQuestManager().getMainQuests().put(991010, quest);
        assertEquals(0, lib.ChangeToTargetLevelTag(991002));
        assertEquals(List.of(41), removed);
        assertEquals(0, lib.ChangeToTargetLevelTag(991002));
        assertEquals(List.of(41), removed);
    }

    @Test
    void anUnscopedOutgoingTagRetiresOnlyItsUnclaimedTides() {
        tag(991001, 0, "[41,42,43]");
        for (int id : List.of(41, 42, 43)) {
            var group = SceneGroup.of(id);
            group.dynamic_load = true;
            group.dontUnload = id == 43;
            scene.getLoadedGroups().add(group);
        }
        assertEquals(0, lib.ChangeToTargetLevelTag(991002));
        assertEquals(List.of(41), removed);
        assertEquals(removed, stopped);
    }

    @Test
    void changingTagsCannotUnloadTheCurrentChallenge() {
        var group = SceneGroup.of(41);
        group.dynamic_load = true;
        scene.getLoadedGroups().add(group);
        scene.setChallenge(new emu.grasscutter.game.dungeons.challenge.WorldChallenge(
                scene, group, 1, 1, List.of(), 60, 1, List.of()));
        assertEquals(0, lib.ChangeToTargetLevelTag(991002));
        assertTrue(removed.isEmpty());
    }

    @Test
    void eventIncludesTheSeriesWhilePreservingExistingTagArguments() {
        assertEquals(0, lib.ChangeToTargetLevelTag(991002));
        assertEquals(1, events.size());
        var event = events.getFirst();
        assertEquals(991002, event.param1);
        assertEquals(991001, event.param2);
        assertEquals(991000, event.param3);
    }

    @Test
    void unknownTagDoesNotRetireAnything() {
        assertEquals(-1, lib.ChangeToTargetLevelTag(-1));
        assertTrue(removed.isEmpty());
        assertTrue(events.isEmpty());
    }

    @Test
    void aGuestsQuestSuiteKeepsItsGroupAlive() {
        var guest = new TestWorld.TestPlayer();
        guest.setUid(991099);
        guest.setScene(scene);
        scene.getPlayers().add(guest);
        var quest = new GameMainQuest(guest, 991011);
        quest.getQuestGroupSuites().add(QuestGroupSuite.of().scene(3).group(41).suite(1).build());
        guest.getQuestManager().getMainQuests().put(991011, quest);
        var group = SceneGroup.of(41);
        group.dynamic_load = true;
        scene.getLoadedGroups().add(group);
        assertEquals(0, lib.ChangeToTargetLevelTag(991002));
        assertTrue(removed.isEmpty());
    }

    @Test
    void sceneIndependentTagsKeepSharedGroupsButOtherScenesDoNot() {
        tag(991003, 0, "[41]");
        tag(991004, 6, "[45]");
        assertEquals(0, lib.ChangeToTargetLevelTag(991003));
        assertEquals(0, lib.ChangeToTargetLevelTag(991004));
        for (int id : List.of(41, 45)) {
            var group = SceneGroup.of(id);
            group.dynamic_load = true;
            scene.getLoadedGroups().add(group);
        }
        assertEquals(0, lib.ChangeToTargetLevelTag(991002));
        assertEquals(List.of(45), removed);
    }
}
