package emu.grasscutter.game.quest;

import static emu.grasscutter.config.Configuration.GAME_OPTIONS;
import static emu.grasscutter.config.Configuration.SERVER;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.MainQuestData;
import emu.grasscutter.data.binout.config.ConfigGlobalCombat;
import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.game.world.TestWorld;
import emu.grasscutter.scripts.SceneScriptManager;
import emu.grasscutter.scripts.ScriptLoader;
import emu.grasscutter.scripts.data.SceneBlock;
import emu.grasscutter.scripts.data.SceneGroup;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(ServerResourceFixture.class)
final class TemporaryQuestGroupsTest {
    private static final int GROUP = 133217122;
    private static final int STEP = 7221106;
    private static final int PARENT = 72211;
    private final TestWorld.TestPlayer player = new TestWorld.TestPlayer();
    private final SceneBlock block = new SceneBlock();
    private final SceneGroup group = SceneGroup.of(GROUP);
    private boolean enabled, bigWorld, busy, ready = true;
    private Consumer<Boolean> pending;
    private MainQuestData original;
    private ConfigGlobalCombat combat;
    private TestWorld.TestScene scene;
    private GameQuest quest;
    private int loads, removals;

    @BeforeEach
    void setup() throws Exception {
        enabled = GAME_OPTIONS.questing.enabled;
        bigWorld = SERVER.game.enableScriptInBigWorld;
        combat = GameData.getConfigGlobalCombat();
        original = GameData.getMainQuestDataMap().get(PARENT);
        ScriptLoader.init();
        SERVER.game.enableScriptInBigWorld = false;
        GAME_OPTIONS.questing.enabled = true;
        scene = new TestWorld.TestScene(TestWorld.create(player), 3, SceneType.SCENE_WORLD) {
            private final SceneScriptManager scripts = new SceneScriptManager(this) {
                @Override public boolean isExecutingScripts() { return busy; }
                @Override public boolean isInit() { return ready; }
                @Override public Map<Integer, SceneBlock> getBlocks() { return Map.of(1, block); }
                @Override public void whenInitialized(Consumer<Boolean> callback) { pending = callback; }
            };
            @Override public SceneScriptManager getScriptManager() {
                return scripts == null ? super.getScriptManager() : scripts;
            }
            @Override public void broadcastPacket(emu.grasscutter.net.packet.BasePacket packet) {}
            @Override public boolean loadBlock(SceneBlock unused) { return false; }
            @Override public boolean unregisterDynamicGroup(int id) {
                assertEquals(GROUP, id);
                getTemporaryQuestGroups().forget(id);
                removals++;
                return getLoadedGroups().remove(group);
            }
            @Override public int loadDynamicGroup(int id) {
                assertEquals(GROUP, id);
                loads++;
                getLoadedGroups().add(group);
                return 1;
            }
        };
        scene.getPlayers().add(player);
        player.setScene(scene);
        group.dynamic_load = true;
        block.groups.put(GROUP, group);
        SERVER.game.enableScriptInBigWorld = true;

        var gson = new Gson();
        GameData.getMainQuestDataMap().put(PARENT,
                gson.fromJson("{id:72211,type:'WQ'}", MainQuestData.class));
        var parent = new GameMainQuest(player, PARENT) {
            @Override public void save() { Assertions.fail("Must not write a synthetic suite"); }
        };
        player.getQuestManager().getMainQuests().put(PARENT, parent);
        var data = gson.fromJson("""
                {subId:7221106,mainId:72211,order:7,guide:{guideScene:3},
                 acceptCondComb:'LOGIC_NONE',acceptCond:[{type:'QUEST_COND_STATE_EQUAL',param:[7221105,3]}],
                 gainItems:[],finishCondComb:'LOGIC_NONE',beginExec:[],failCond:[],failExec:[],
                 finishCond:[{type:'QUEST_CONTENT_LUA_NOTIFY',param:[0,0],
                    param_str:'7221106',count:1}],
                 finishExec:[{type:'QUEST_EXEC_ADD_QUEST_PROGRESS',param:['7221111','1']}]}
                """, QuestData.class);
        quest = new GameQuest(parent, data) {
            @Override public void triggerStateEvents() {}
            @Override public void save() {}
        };
        quest.setState(QuestState.QUEST_STATE_UNFINISHED);
        parent.getChildQuests().put(STEP, quest);
        var prior = new GameQuest(parent, gson.fromJson(
                "{subId:7221105,mainId:72211,order:6,finishCond:[],failCond:[]}", QuestData.class));
        prior.setState(QuestState.QUEST_STATE_FINISHED);
        parent.getChildQuests().put(7221105, prior);
    }

    @AfterEach
    void restore() {
        if (original == null) GameData.getMainQuestDataMap().remove(PARENT);
        else GameData.getMainQuestDataMap().put(PARENT, original);
        GameData.setConfigGlobalCombat(combat);
        SERVER.game.enableScriptInBigWorld = bigWorld;
        GAME_OPTIONS.questing.enabled = enabled;
    }

    private void tick() {
        for (int i = 0; i < 3; i++) scene.getScheduler().runTasks();
    }

    private void retire() {
        scene.getTemporaryQuestGroups().retireInactive(scene);
    }

    @Test
    void aTemporaryGroupLastsForTheActiveStepAndCleansUpOnce() {
        WorldQuestGroups.onStart(quest);
        WorldQuestGroups.onSceneEntered(player, scene);
        tick();
        assertEquals(1, loads);
        retire();
        assertEquals(0, removals);
        quest.setState(QuestState.QUEST_STATE_FINISHED);
        retire();
        retire();
        assertEquals(1, removals);
        assertTrue(quest.getMainQuest().getQuestGroupSuites().isEmpty());
    }

    @Test
    void anExistingGroupIsNeverAdopted() {
        scene.getLoadedGroups().add(group);
        WorldQuestGroups.onStart(quest);
        tick();
        assertEquals(0, loads);
        quest.setState(QuestState.QUEST_STATE_FINISHED);
        retire();
        assertTrue(scene.getLoadedGroups().contains(group));
    }

    @Test
    void nativeReloadDoesNotInheritOwnership() {
        WorldQuestGroups.onStart(quest);
        tick();
        assertEquals(1, loads);
        scene.unregisterDynamicGroup(GROUP);
        scene.loadDynamicGroup(GROUP);
        quest.setState(QuestState.QUEST_STATE_UNSTARTED);
        retire();
        assertEquals(1, removals);
        assertTrue(scene.getLoadedGroups().contains(group));
    }

    @Test
    void anActiveChallengeMayTakeOverAQuestGroup() {
        WorldQuestGroups.onStart(quest);
        tick();
        assertEquals(1, loads);
        scene.setChallenge(new emu.grasscutter.game.dungeons.challenge.WorldChallenge(
                scene, group, 1, 1, java.util.List.of(), 60, 1, java.util.List.of()));
        scene.getChallenge().start();
        assertTrue(scene.getChallenge().inProgress());
        quest.setState(QuestState.QUEST_STATE_FINISHED);
        retire();
        assertEquals(0, removals);
        scene.getChallenge().finishSuccessQuiet();
        retire();
        assertEquals(1, removals);
    }

    @Test
    void anAbortedChallengeAttachedBeforeTheQuestEndsCannotKeepTheGroupAlive() {
        WorldQuestGroups.onStart(quest);
        tick();
        var challenge = new emu.grasscutter.game.dungeons.challenge.WorldChallenge(
                scene, group, 1, 1, java.util.List.of(), 60, 1, java.util.List.of());
        scene.setChallenge(challenge);
        challenge.start();
        challenge.abortQuiet();
        assertSame(challenge, scene.getChallenge());
        assertFalse(challenge.inProgress());
        quest.setState(QuestState.QUEST_STATE_FINISHED);
        retire();
        retire();
        assertEquals(1, removals);
    }

    @Test
    void aRewindReleasesOnlyThePreviouslyOwnedGroup() {
        WorldQuestGroups.onStart(quest);
        tick();
        quest.setState(QuestState.QUEST_STATE_UNSTARTED);
        retire();
        assertEquals(1, removals);
        quest.setState(QuestState.QUEST_STATE_UNFINISHED);
        WorldQuestGroups.onStart(quest);
        tick();
        assertEquals(2, loads);
        group.dontUnload = true;
        quest.setState(QuestState.QUEST_STATE_FINISHED);
        retire();
        assertEquals(1, removals);
    }

    @Test
    void aSavedSuiteTakesPriorityEvenWhenAddedAfterTheLoad() {
        WorldQuestGroups.onStart(quest);
        tick();
        assertEquals(1, loads);
        quest.getMainQuest().rememberRegisteredGroup(
                QuestGroupSuite.of().scene(3).group(GROUP).suite(2).build());
        quest.setState(QuestState.QUEST_STATE_FINISHED);
        retire();
        assertEquals(0, removals);
    }

    @Test
    void completionDoesNotInterruptAnExecutingGroupAction() {
        WorldQuestGroups.onStart(quest);
        tick();
        assertEquals(1, loads);
        busy = true;
        quest.setState(QuestState.QUEST_STATE_FINISHED);
        retire();
        assertEquals(0, removals);
        busy = false;
        retire();
        assertEquals(1, removals);
    }
}
