package emu.grasscutter.game.quest.exec;

import static emu.grasscutter.config.Configuration.SERVER;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.config.ConfigGlobalCombat;
import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.quest.*;
import emu.grasscutter.game.quest.enums.*;
import emu.grasscutter.game.world.*;
import emu.grasscutter.scripts.SceneScriptManager;
import emu.grasscutter.scripts.ScriptLoader;
import emu.grasscutter.scripts.data.SceneGroup;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

@ExtendWith(ServerResourceFixture.class)
final class QuestFlowStageTest {
    @TempDir Path dir;
    private final TestWorld.TestPlayer host = new TestWorld.TestPlayer();
    private final Map<Integer, SceneGroupInstance> groups = new HashMap<>();
    private final ExecRefreshWorldQuestFlowGroupSuite handler = new ExecRefreshWorldQuestFlowGroupSuite();
    private boolean enabled, ready = true;
    private ConfigGlobalCombat combat;
    private TestWorld.TestScene scene;
    private GameQuest task;
    private Consumer<Boolean> pending;
    private int changes, groupWrites;

    @BeforeEach
    void setup() throws Exception {
        enabled = SERVER.game.enableScriptInBigWorld;
        combat = GameData.getConfigGlobalCombat();
        SERVER.game.enableScriptInBigWorld = false;
        ScriptLoader.init();
        scene = new TestWorld.TestScene(TestWorld.create(host), 3, SceneType.SCENE_WORLD) {
            private final SceneScriptManager manager = new SceneScriptManager(this) {
                @Override public boolean isInit() { return ready; }
                @Override public void whenInitialized(Consumer<Boolean> callback) { pending = callback; }
                @Override public SceneGroupInstance getGroupInstanceById(int id) { return groups.get(id); }
                @Override public void saveFlowState(SceneGroupInstance instance) { groupWrites++; }
                @Override public boolean refreshGroupSuite(int id, int suite) {
                    groups.get(id).setActiveSuiteId(suite);
                    changes++;
                    return true;
                }
            };
            @Override public SceneScriptManager getScriptManager() {
                return manager == null ? super.getScriptManager() : manager;
            }
        };
        host.setScene(scene);
        var data = new Gson().fromJson("""
                {mainId:99051,subId:9905102,guide:{guideScene:3},finishCond:[],failCond:[]}
                """, QuestData.class);
        var parent = new GameMainQuest(host, 99051);
        task = new GameQuest(parent, data);
        parent.getChildQuests().put(9905102, task);
        host.getQuestManager().getMainQuests().put(99051, parent);
        task.setState(QuestState.QUEST_STATE_FINISHED);
        var file = Files.writeString(dir.resolve("group.lua"), """
                init_config={io_type=1,sub_flow_type=1,father_quest=99051,suite=1}
                local stage={gadgets={},monsters={},npcs={},regions={},triggers={},variables={}}
                suite_disk={stage,stage}
                """);
        for (int id : List.of(91, 92)) {
            var group = SceneGroup.of(id);
            group.overrideScriptPath = file.toString();
            var instance = new SceneGroupInstance(group.load(3), host);
            instance.setActiveSuiteId(1);
            groups.put(id, instance);
        }
    }

    @AfterEach
    void restore() {
        GameData.setConfigGlobalCombat(combat);
        SERVER.game.enableScriptInBigWorld = enabled;
    }

    @Test
    void registerByNameAndKeepInternalKeysDistinct() {
        var type = QuestExec.QUEST_EXEC_REFRESH_WORLD_QUEST_FLOW_GROUP_SUITE;
        assertSame(type, QuestExec.getContentTriggerByName(type.name()));
        assertNotSame(type, QuestExec.getContentTriggerByValue(type.getValue()));
        assertEquals(1, Arrays.stream(QuestExec.values())
                .filter(e -> e.getValue() == type.getValue()).count());
    }

    @Test
    void multipleStagesAreCheckedBeforeApplyingAndReplaysAreIdempotent() {
        assertFalse(handler.execute(task, null, "91,2;92,3"));
        assertFalse(handler.execute(task, null, "91,2;93,1"));
        assertEquals(0, changes);
        assertTrue(handler.execute(task, null, "91,2; 92, 2"));
        assertTrue(handler.execute(task, null, "91,2;92,2"));
        assertEquals(2, changes);
        assertEquals(2, groupWrites);
    }

    @Test
    void malformedOrDuplicatePairsCannotPartiallyApply() {
        for (String value : List.of("91,2;", "91,2;91,1", "1,2,3", "-91,2", "91,0",
                "91,2.5", "4294967387,2", "91,2;null"))
            assertFalse(handler.execute(task, null, value), value);
        assertFalse(handler.execute(task, null, "91,2", "92,2"));
        assertEquals(0, changes);
    }

    @Test
    void wrongParentSceneAndSubtypeAreRejected() {
        var config = groups.get(91).getLuaGroup().init_config;
        config.father_quest++;
        assertFalse(handler.execute(task, null, "91,2"));
        config.father_quest--;
        config.sub_flow_type = 0;
        assertFalse(handler.execute(task, null, "91,2"));
        config.sub_flow_type = 1;
        task.getQuestData().getGuide().setGuideScene(6);
        assertFalse(handler.execute(task, null, "91,2"));
        assertEquals(0, changes);
    }

    @Test
    void optionalGuideSceneStillRequiresLoadedMatchingParentAndSubtype() {
        task.getQuestData().getGuide().setGuideScene(0);
        assertFalse(handler.execute(task, null, "91,2;93,2"));
        var config = groups.get(91).getLuaGroup().init_config;
        config.father_quest++;
        assertFalse(handler.execute(task, null, "91,2"));
        config.father_quest--;
        config.sub_flow_type = 0;
        assertFalse(handler.execute(task, null, "91,2"));
        assertEquals(0, changes);
        config.sub_flow_type = 1;
        assertTrue(handler.execute(task, null, "91,2"));
        assertEquals(2, groups.get(91).getActiveSuiteId());
        assertEquals(1, groupWrites);
    }

    @Test
    void missingGuideDoesNotPreventAValidatedLocalTransition() {
        var data = new Gson().fromJson(
                "{mainId:99051,subId:9905102,finishCond:[],failCond:[]}", QuestData.class);
        var parent = task.getMainQuest();
        var noGuide = new GameQuest(parent, data);
        parent.getChildQuests().put(9905102, noGuide);
        noGuide.setState(QuestState.QUEST_STATE_FINISHED);
        assertTrue(handler.execute(noGuide, null, "92,2"));
        assertEquals(2, groups.get(92).getActiveSuiteId());
    }

    @Test
    void deferredFinishWaitsForFirstVisibilityPass() {
        var delayed = groups.remove(91);
        ready = false;
        assertTrue(handler.execute(task, null, "91,2;92,2"));
        pending.accept(true);
        ready = true;
        scene.getScheduler().runTasks();
        assertEquals(0, changes);
        groups.put(91, delayed);
        tick();
        assertEquals(2, changes);
        assertEquals(2, groupWrites);
    }

    private void tick() {
        for (int i = 0; i < 3; i++) scene.getScheduler().runTasks();
    }

    @Test
    void sceneTransferAndRewindInvalidateDelayedActions() {
        ready = false;
        assertTrue(handler.execute(task, null, "91,2"));
        pending.accept(true);
        host.setEnterSceneToken(19);
        ready = true;
        tick();
        assertEquals(0, changes);
        ready = false;
        assertTrue(handler.execute(task, null, "91,2"));
        pending.accept(true);
        task.setState(QuestState.QUEST_STATE_UNFINISHED);
        ready = true;
        tick();
        assertEquals(0, changes);
    }

    @Test
    void delayedActionsRunOnlyAfterSuccessfulInitialization() {
        ready = false;
        assertTrue(handler.execute(task, null, "91,2"));
        pending.accept(false);
        tick();
        assertEquals(0, changes);
        assertTrue(handler.execute(task, null, "91,2"));
        pending.accept(true);
        ready = true;
        tick();
        assertEquals(1, changes);
    }
}
