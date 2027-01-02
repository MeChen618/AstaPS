package emu.grasscutter.game.quest;

import static emu.grasscutter.config.Configuration.GAME_OPTIONS;
import static emu.grasscutter.config.Configuration.SERVER;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.config.ConfigGlobalCombat;
import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.quest.enums.ParentQuestState;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.game.world.Scene;
import emu.grasscutter.game.world.SceneGroupInstance;
import emu.grasscutter.game.world.TestWorld;
import emu.grasscutter.game.world.World;
import emu.grasscutter.scripts.SceneScriptManager;
import emu.grasscutter.scripts.data.SceneGroup;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(ServerResourceFixture.class)
final class LiyueWangshuMonsterRecoveryTest {
    private static final int MAIN = 1003;
    private static final int STEP = 100314;
    private static final int GROUP = 133104424;

    private final TestWorld.TestPlayer player = new TestWorld.TestPlayer();
    private final List<Integer> refreshes = new ArrayList<>();
    private boolean enabled, bigWorld;
    private ConfigGlobalCombat combat;
    private TestWorld.TestScene scene;
    private SceneScriptManager scripts;
    private SceneGroupInstance instance;
    private GameMainQuest main;
    private GameQuest quest;

    @BeforeEach
    void setup() throws Exception {
        enabled = GAME_OPTIONS.questing.enabled;
        bigWorld = SERVER.game.enableScriptInBigWorld;
        combat = GameData.getConfigGlobalCombat();
        GAME_OPTIONS.questing.enabled = true;
        SERVER.game.enableScriptInBigWorld = false;

        var world = TestWorld.create(player);
        var scenes = World.class.getDeclaredField("scenes");
        scenes.setAccessible(true);
        scenes.set(world, new Int2ObjectOpenHashMap<Scene>());

        scene = new TestWorld.TestScene(world, 3, SceneType.SCENE_WORLD) {
            @Override
            public SceneScriptManager getScriptManager() {
                return scripts == null ? super.getScriptManager() : scripts;
            }
        };
        scene.getPlayers().add(player);
        player.setScene(scene);
        player.setSceneId(3);
        world.getScenes().put(3, scene);
        scene.finishLoading();

        instance = new SceneGroupInstance(SceneGroup.of(GROUP), player);
        instance.setActiveSuiteId(1);
        scripts =
                new SceneScriptManager(scene) {
                    @Override
                    public boolean isInit() {
                        return true;
                    }

                    @Override
                    public boolean isDestroyed() {
                        return false;
                    }

                    @Override
                    public SceneGroupInstance getGroupInstanceById(int id) {
                        return id == GROUP ? instance : null;
                    }

                    @Override
                    public boolean refreshGroupSuite(int groupId, int suite, GameQuest quest) {
                        if (groupId != GROUP || suite <= 0) return false;
                        refreshes.add(suite);
                        instance.setActiveSuiteId(suite);
                        return true;
                    }
                };

        main =
                new GameMainQuest(player, MAIN) {
                    @Override
                    public void save() {}
                };
        player.getQuestManager().getMainQuests().put(MAIN, main);
        var data =
                new Gson()
                        .fromJson(
                                """
                                {mainId:1003,subId:100314,finishCond:[
                                  {type:'QUEST_CONTENT_CLEAR_GROUP_MONSTER',param:[133104424,0]}
                                ],failCond:[]}
                                """,
                                QuestData.class);
        quest =
                new GameQuest(main, data) {
                    @Override
                    public void triggerStateEvents() {}

                    @Override
                    public void save() {}
                };
        main.getChildQuests().put(STEP, quest);
        quest.setState(QuestState.QUEST_STATE_UNFINISHED);
        SERVER.game.enableScriptInBigWorld = true;
    }

    @AfterEach
    void restore() {
        GameData.setConfigGlobalCombat(combat);
        SERVER.game.enableScriptInBigWorld = bigWorld;
        GAME_OPTIONS.questing.enabled = enabled;
    }

    private void tick() {
        for (int i = 0; i < 3; i++) scene.getScheduler().runTasks();
    }

    @Test
    void mapsTheReviewedQuestStateToTheHunterSuite() throws Exception {
        assertEquals(2, LiyueWangshuMonsterRecovery.suiteFor(main));
        quest.setState(QuestState.QUEST_STATE_FINISHED);
        assertEquals(3, LiyueWangshuMonsterRecovery.suiteFor(main));
        quest.setState(QuestState.QUEST_STATE_UNSTARTED);
        assertEquals(0, LiyueWangshuMonsterRecovery.suiteFor(main));
        quest.setState(QuestState.QUEST_STATE_UNFINISHED);
        var state = GameMainQuest.class.getDeclaredField("state");
        state.setAccessible(true);
        state.set(main, ParentQuestState.PARENT_QUEST_STATE_FINISHED);
        assertEquals(0, LiyueWangshuMonsterRecovery.suiteFor(main));
    }

    @Test
    void rejectsAQuestWithoutTheReviewedMonsterObjective() {
        quest.getQuestData()
                .getFinishCond()
                .get(0)
                .setType(emu.grasscutter.game.quest.enums.QuestContent.QUEST_CONTENT_COMPLETE_TALK);
        assertEquals(0, LiyueWangshuMonsterRecovery.suiteFor(main));
    }

    @Test
    void sceneLoadSelectsThePendingMonsterSuite() {
        assertEquals(2, LiyueSceneGroupRecovery.selectSuite(scene, instance));
        quest.setState(QuestState.QUEST_STATE_FINISHED);
        assertEquals(3, LiyueSceneGroupRecovery.selectSuite(scene, instance));
        quest.setState(QuestState.QUEST_STATE_UNSTARTED);
        assertEquals(0, LiyueSceneGroupRecovery.selectSuite(scene, instance));
    }

    @Test
    void questStartSwitchesAnAlreadyLoadedGroupToSuiteTwo() {
        LiyueWangshuMonsterRecovery.ensure(quest);
        tick();
        assertEquals(List.of(2), refreshes);
        assertEquals(2, instance.getActiveSuiteId());
        LiyueWangshuMonsterRecovery.ensure(quest);
        tick();
        assertEquals(List.of(2), refreshes);
    }

    @Test
    void sceneLoadRestoresTheExistingStuckSaveWithoutDuplicating() {
        LiyueWangshuMonsterRecovery.onSceneLoaded(player);
        tick();
        assertEquals(List.of(2), refreshes);
        assertEquals(2, instance.getActiveSuiteId());
        LiyueWangshuMonsterRecovery.onSceneLoaded(player);
        tick();
        assertEquals(List.of(2), refreshes);
    }

    @Test
    void finishedQuestSceneLoadSelfHealsStaleSuiteTwoToSuiteThree() {
        instance.setActiveSuiteId(2);
        quest.setState(QuestState.QUEST_STATE_FINISHED);
        LiyueWangshuMonsterRecovery.onSceneLoaded(player);
        tick();
        assertEquals(List.of(3), refreshes);
        assertEquals(3, instance.getActiveSuiteId());
    }

    @Test
    void doesNotInterveneBeforeTheHunterStepStarts() {
        quest.setState(QuestState.QUEST_STATE_UNSTARTED);
        LiyueWangshuMonsterRecovery.onSceneLoaded(player);
        LiyueWangshuMonsterRecovery.ensure(quest);
        tick();
        assertTrue(refreshes.isEmpty());
        assertEquals(1, instance.getActiveSuiteId());
    }
}
