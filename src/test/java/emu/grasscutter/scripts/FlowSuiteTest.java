package emu.grasscutter.scripts;

import static emu.grasscutter.config.Configuration.SERVER;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.config.ConfigGlobalCombat;
import emu.grasscutter.data.excels.GadgetData;
import emu.grasscutter.data.excels.monster.MonsterData;
import emu.grasscutter.game.entity.*;
import emu.grasscutter.game.props.FightProperty;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.world.*;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.scripts.constants.EventType;
import emu.grasscutter.scripts.data.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.luaj.vm2.LuaValue;

@ExtendWith(ServerResourceFixture.class)
final class FlowSuiteTest {
    // Independent fixture. A moving group keeps its NPC and chest through the first wave.
    private static final String SCRIPT = """
            local p = { x = 1, y = 2, z = 3 }
            init_config = { io_type = 1, suite = 1 }
            monsters = { {config_id=11,monster_id=991607,pos=p,rot=p,level=1} }
            gadgets = { {config_id=21,gadget_id=991606,pos=p,rot=p,state=7},
                        {config_id=22,gadget_id=991606,pos=p,rot=p,state=5} }
            npcs = { {config_id=31,npc_id=201,pos=p,rot=p} }
            regions = { {config_id=41,pos=p,shape=1,radius=5},
                        {config_id=42,pos=p,shape=1,radius=3} }
            triggers = { {config_id=51,name="first",event=EventType.EVENT_ENTER_REGION,
                          source="",condition="",action="enter",trigger_count=1},
                         {config_id=52,name="second",event=EventType.EVENT_ANY_MONSTER_DIE,
                          source="",condition="",action="die",trigger_count=1} }
            variables = { {name="phase",value=0,no_refresh=false} }
            suite_disk = {
              {gadgets={{config_id=21,state=101}},monsters={},npcs={31},regions={41},
               triggers={"first"},variables={{name="phase",value=1}}},
              {gadgets={{config_id=21,state=202},{config_id=22,state=0}},
               monsters={{config_id=11}},npcs={{config_id=31}},regions={42},
               triggers={"second"},variables={{name="phase",value=2}}},
              {gadgets={{config_id=22,state=9}},monsters={11},npcs={},regions={},
               triggers={},variables={{name="phase",value=3}}}
            }
            function enter(context, evt)
                return ScriptLib.GoToFlowSuite(context, 77, 2)
            end
            function die(context, evt)
                return ScriptLib.SetFlowSuite(context, 77, 3)
            end
            function refresh(context, evt)
                return ScriptLib.RefreshGroup(context, {group_id = 77, suite = 1})
            end
            function extra(context, evt)
                return ScriptLib.AddExtraFlowSuite(context, 77, 2, FlowSuiteOperatePolicy.COMPLETE)
            end
            """;
    @TempDir Path directory;
    private final TestWorld.TestPlayer player = new TestWorld.TestPlayer();
    private ConfigGlobalCombat oldCombat;
    private GadgetData oldGadget;
    private MonsterData oldMonster;
    private TestWorld.TestScene scene;
    private SceneScriptManager scripts;
    private SceneGroup group;
    private SceneGroupInstance instance;
    private ScriptLib lib;
    private int saves;
    private final List<Integer> refreshedStages = new ArrayList<>();
    private boolean enabled;

    private SceneGroup load(String text) throws Exception {
        var path = Files.createTempFile(directory, "stage", ".lua");
        Files.writeString(path, text);
        var loaded = SceneGroup.of(77);
        loaded.overrideScriptPath = path.toAbsolutePath().toString();
        return loaded.load(3);
    }

    @BeforeEach
    void setup() throws Exception {
        oldCombat = GameData.getConfigGlobalCombat();
        enabled = SERVER.game.enableScriptInBigWorld;
        SERVER.game.enableScriptInBigWorld = false;
        ScriptLoader.init();
        var gson = new Gson();
        oldGadget = GameData.getGadgetDataMap().put(991606,
                gson.fromJson("{id:991606,jsonName:'Test'}", GadgetData.class));
        oldMonster = GameData.getMonsterDataMap().put(991607,
                gson.fromJson("{id:991607,hpBase:100,type:'MONSTER_ENV_ANIMAL'}", MonsterData.class));
        group = load(SCRIPT);
        instance = new SceneGroupInstance(group, player);
        attach();
    }

    private void attach() {
        scene = new TestWorld.TestScene(TestWorld.create(player), 3, SceneType.SCENE_WORLD) {
            @Override public SceneScriptManager getScriptManager() {
                return scripts == null ? super.getScriptManager() : scripts;
            }
            @Override public void broadcastPacket(BasePacket packet) {}
            @Override public void killEntity(GameEntity target, int attacker) {
                assertFalse(Thread.holdsLock(this));
                super.killEntity(target, attacker);
                getEntities().remove(target.getId());
            }
        };
        scripts = new SceneScriptManager(scene) {
            @Override public SceneGroupInstance getGroupInstanceById(int id) {
                return id == 77 ? instance : null;
            }
            @Override public SceneGroupInstance getCachedGroupInstanceById(int id) {
                return getGroupInstanceById(id);
            }
            @Override public void addEntities(List<? extends GameEntity> entities) {
                for (var e : entities) scene.getEntities().put(e.getId(), e);
            }
            @Override public Future<?> callEvent(ScriptArgs args) {
                if (args.type == EventType.EVENT_GROUP_REFRESH && args.getGroupId() == 77)
                    refreshedStages.add(instance.getActiveSuiteId());
                return CompletableFuture.completedFuture(null);
            }
            @Override public void saveFlowState(SceneGroupInstance saved) {
                assertSame(instance, saved);
                saves++;
            }
        };
        player.setScene(scene);
        lib = ScriptLoader.getScriptLib();
        lib.setSceneScriptManager(scripts);
        lib.setCurrentGroup(group);
    }

    @AfterEach
    void restore() {
        if (lib != null) {
            lib.removeCurrentGroup();
            lib.removeSceneScriptManager();
        }
        if (oldGadget == null) GameData.getGadgetDataMap().remove(991606);
        else GameData.getGadgetDataMap().put(991606, oldGadget);
        if (oldMonster == null) GameData.getMonsterDataMap().remove(991607);
        else GameData.getMonsterDataMap().put(991607, oldMonster);
        GameData.setConfigGlobalCombat(oldCombat);
        SERVER.game.enableScriptInBigWorld = enabled;
    }

    private GameEntity entity(int id) {
        return scene.getEntityByConfigId(id, 77);
    }

    private void start() {
        assertEquals(1, scripts.restoreGroup(instance, 0));
    }

    private int call(String name) {
        var function = (LuaValue) group.getBindings().get(name);
        return function.call(ScriptLoader.getScriptLibLua(), LuaValue.NIL).checkint();
    }

    @Test
    void initialStateAndLuaTransitionUseTheAuthoredMembers() {
        start();
        var actor = entity(31);
        var gadget = (EntityGadget) entity(21);
        assertInstanceOf(EntityNPC.class, actor);
        assertEquals(101, gadget.getState());
        assertEquals(1, scripts.getVariables(77).get("phase"));
        assertEquals(1, scripts.getTriggersByEvent(EventType.EVENT_ENTER_REGION).size());
        assertEquals(0, call("enter"));
        assertSame(actor, entity(31));
        assertSame(gadget, entity(21));
        assertEquals(202, gadget.getState());
        assertInstanceOf(EntityMonster.class, entity(11));
        assertEquals(2, scripts.getVariables(77).get("phase"));
        assertTrue(scripts.getTriggersByEvent(EventType.EVENT_ENTER_REGION).isEmpty());
        assertEquals(1, scripts.getTriggersByEvent(EventType.EVENT_ANY_MONSTER_DIE).size());
    }

    @Test
    void selectionChangesOnlyTheNextEntryAndRetiresOldMembers() {
        start();
        assertEquals(0, call("die"));
        assertEquals(3, instance.getTargetSuiteId());
        assertEquals(1, instance.getActiveSuiteId());
        assertNotNull(entity(31));
        assertNull(entity(22));
        attach();
        assertEquals(3, scripts.restoreGroup(instance, 0));
        assertEquals(0, instance.getTargetSuiteId());
        assertEquals(3, scripts.getVariables(77).get("phase"));
        assertNotNull(entity(11));
        assertNull(entity(21));
        assertNull(entity(31));
    }

    @Test
    void reloadDoesNotResetProgressAndANewPhaseMayReuseAMonster() {
        start();
        assertEquals(0, lib.GoToFlowSuite(77, 2));
        ((EntityGadget) entity(21)).setState(73);
        scripts.getVariables(77).put("phase", 17);
        instance.getDeadEntities().add(11);
        instance.markScriptGadgetDestroyed(22);
        attach();
        assertEquals(2, scripts.restoreGroup(instance, 0));
        assertEquals(73, ((EntityGadget) entity(21)).getState());
        assertEquals(17, scripts.getVariables(77).get("phase"));
        assertNull(entity(11));
        assertNull(entity(22));
        assertEquals(0, lib.GoToFlowSuite(77, 3));
        assertNotNull(entity(11));
        assertNull(entity(22));
        assertNull(entity(31));
    }

    @Test
    void questStageRefreshReconcilesTheLiveExtraSuite() {
        start();
        assertEquals(0, call("extra"));
        var existing = (EntityGadget) entity(22);
        assertEquals(0, existing.getState());
        assertTrue(scripts.refreshGroupSuite(77, 3));
        assertEquals(3, instance.getActiveSuiteId());
        assertSame(existing, entity(22));
        assertEquals(9, existing.getState());
        assertNull(entity(21));
        assertNull(entity(31));
        assertEquals(0, scene.kills);
    }

    @Test
    void questRefreshRetiresEntitiesExclusiveToAnExtraSuite() throws Exception {
        group = load(SCRIPT.replace("monsters={11},npcs={}", "monsters={},npcs={}"));
        instance = new SceneGroupInstance(group, player);
        start();
        assertNull(entity(11));
        assertEquals(0, call("extra"));
        assertNotNull(entity(11));
        assertTrue(scripts.refreshGroupSuite(77, 3));
        assertNull(entity(11));
        assertEquals(9, ((EntityGadget) entity(22)).getState());
        assertEquals(0, scene.kills);
    }

    @Test
    void additivePolicyAndConditionalRemovalPreserveLaterChanges() {
        start();
        var gadget = (EntityGadget) entity(21);
        assertEquals(0, lib.AddExtraFlowSuite(0, 2, 0));
        assertEquals(101, gadget.getState());
        assertEquals(1, instance.getActiveSuiteId());
        int count = scene.getEntities().size();
        assertEquals(0, call("extra"));
        assertEquals(count, scene.getEntities().size());
        assertEquals(202, gadget.getState());
        gadget.setState(71);
        assertEquals(0, lib.RemoveExtraFlowSuite(77, 2, 1));
        assertSame(gadget, entity(21));
        assertEquals(0, lib.RemoveExtraFlowSuite(77, 2, 0));
        assertNull(entity(21));
        assertEquals(0, scene.kills);
    }

    @Test
    void killDoesNotHoldTheSceneMonitorOrAwardKillsForNpcs() {
        start();
        assertEquals(0, lib.GoToFlowSuite(77, 2));
        assertEquals(0, lib.KillExtraFlowSuite(77, 2, 0));
        assertEquals(3, scene.kills);
        assertNull(entity(31));
    }

    @Test
    void invalidRequestsDoNotMutateTheStage() {
        start();
        assertNotEquals(0, lib.GoToFlowSuite(77, 1));
        assertNotEquals(0, lib.GoToFlowSuite(77, 0));
        assertNotEquals(0, lib.AddExtraFlowSuite(77, 2, 2));
        assertNotEquals(0, lib.SetFlowSuite(77, 9));
        assertNotEquals(0, lib.RemoveExtraFlowSuite(78, 1, 0));
        assertEquals(0, saves);
        assertEquals(1, instance.getActiveSuiteId());
        assertNotNull(entity(31));
    }

    @Test
    void aMalformedLaterStageCannotBeSilentlyDroppedOrRenumbered() throws Exception {
        for (var broken : List.of("suite_disk[2] = nil", "suite_disk[3].gadgets[1].config_id = 999",
                "suite_disk[2].monsters[1].config_id = 11.5", "suite_disk[3].triggers = {'absent'}",
                "suite_disk[3].regions = {42,42}", "suite_disk[2].npcs = {0}",
                "suite_disk[2].variables[1].name = ''", "suite_disk[2].gadgets[1] = {config_id=21,state='7'}",
                "init_config.suite = 4", "init_config.io_type = 0")) {
            var invalid = load(SCRIPT + "\n" + broken);
            assertTrue(invalid.suites.isEmpty(), broken);
            assertNull(invalid.getSuiteByIndex(1), broken);
        }
    }

    @Test
    void existingOrdinarySuitesWinOverAlternateDefinitions() throws Exception {
        var ordinary = load(SCRIPT + "\nsuites = {{gadgets={22},monsters={},triggers={},regions={}}}");
        assertEquals(1, ordinary.suites.size());
        assertEquals(List.of(22), ordinary.getSuiteByIndex(1).gadgets);
    }

    @Test
    void switchingRemovesOnlyObsoleteRegionsAndNeverDuplicatesThem() throws Exception {
        start();
        var field = SceneScriptManager.class.getDeclaredField("regions");
        field.setAccessible(true);
        var regions = ((Map<?, ?>) field.get(scripts)).values();
        assertEquals(1, regions.size());
        assertEquals(0, lib.AddExtraFlowSuite(77, 2, 0));
        assertEquals(0, lib.AddExtraFlowSuite(77, 2, 0));
        assertEquals(2, regions.size());
        assertEquals(0, lib.GoToFlowSuite(77, 2));
        assertEquals(1, regions.size());
        assertEquals(42, ((EntityRegion) regions.iterator().next()).getConfigId());
        assertEquals(0, lib.GoToFlowSuite(77, 3));
        assertTrue(regions.isEmpty());
    }

    @Test
    void selectingAStageDoesNotPreventEnteringItImmediately() {
        start();
        assertEquals(0, lib.SetFlowSuite(77, 2));
        assertEquals(1, instance.getActiveSuiteId());
        assertEquals(0, lib.GoToFlowSuite(77, 2));
        assertEquals(2, instance.getActiveSuiteId());
        assertNotNull(entity(11));
        assertEquals(2, saves);
    }

    @Test
    void resettingToInitialStageReconcilesLiveExtraMembers() {
        start();
        assertTrue(scripts.refreshGroupSuite(77, 3));
        assertEquals(0, call("extra"));
        assertTrue(scripts.refreshGroupSuite(77, 0));
        assertEquals(1, instance.getActiveSuiteId());
        assertEquals(101, ((EntityGadget) entity(21)).getState());
    }

    @Test
    void staleSelectionFallsBackToTheSavedActiveStage() {
        start();
        instance.setTargetSuiteId(100);
        scripts.getVariables(77).put("phase", 83);
        attach();
        assertEquals(1, scripts.restoreGroup(instance, 0));
        assertEquals(0, instance.getTargetSuiteId());
        assertEquals(83, scripts.getVariables(77).get("phase"));
        assertNotNull(entity(31));
    }

    @Test
    void selectingCurrentStageCancelsOnlyThePendingTransition() {
        start();
        scripts.getVariables(77).put("phase", 92);
        assertEquals(0, lib.SetFlowSuite(77, 3));
        assertEquals(0, lib.SetFlowSuite(77, 1));
        assertEquals(0, instance.getTargetSuiteId());
        attach();
        assertEquals(1, scripts.restoreGroup(instance, 0));
        assertEquals(92, scripts.getVariables(77).get("phase"));
    }

    @Test
    void immediateTransitionSupersedesADifferentPendingSelection() {
        start();
        assertEquals(0, lib.SetFlowSuite(77, 3));
        assertEquals(0, lib.GoToFlowSuite(77, 2));
        assertEquals(0, instance.getTargetSuiteId());
        attach();
        assertEquals(2, scripts.restoreGroup(instance, 0));
        assertEquals(2, scripts.getVariables(77).get("phase"));
    }

    @Test
    void ordinaryPendingRefreshIsNeverConsumedAsAFlowSelection() throws Exception {
        group = load(SCRIPT + """
                suites = {{gadgets={21},monsters={},triggers={},regions={},ban_refresh=true},
                          {gadgets={22},monsters={},triggers={},regions={}}}
                """);
        assertFalse(group.isFlow());
        instance = new SceneGroupInstance(group, player);
        instance.setActiveSuiteId(1);
        instance.setTargetSuiteId(2);
        attach();
        assertEquals(1, scripts.restoreGroup(instance, 0));
        assertEquals(2, instance.getTargetSuiteId());
        assertNotNull(entity(21));
        assertNull(entity(22));
        assertNotEquals(0, lib.SetFlowSuite(77, 1));
        assertEquals(2, instance.getTargetSuiteId());
    }

    @Test
    void resetWithTheInitialStageAlreadyActive() {
        start();
        assertEquals(0, call("extra"));
        assertNotNull(entity(22));
        assertTrue(scripts.refreshGroupSuite(77, 0));
        assertEquals(101, ((EntityGadget) entity(21)).getState());
        assertNull(entity(22));
        assertNull(entity(11));
    }

    @Test
    void refreshingTheCurrentSuiteRecreatesWoundedMonstersWithoutAwardingKills() {
        start();
        assertEquals(0, lib.GoToFlowSuite(77, 2));
        var before = assertInstanceOf(EntityMonster.class, entity(11));
        var hp = FightProperty.FIGHT_PROP_CUR_HP;
        float initial = before.getFightProperty(hp);
        assertTrue(initial > 0);
        before.setFightProperty(hp, initial / 2);
        scripts.refreshGroup(instance); // /group refresh, no suite argument
        var after = assertInstanceOf(EntityMonster.class, entity(11));
        assertNotSame(before, after);
        assertEquals(initial, after.getFightProperty(hp));
        assertEquals(0, scene.kills);
        assertEquals(2, instance.getActiveSuiteId());
    }

    @Test
    void repeatedResetsRetireOnlyTheRemovedMonstersWeapon() {
        GameData.getMonsterDataMap().put(991607, new Gson().fromJson(
                "{id:991607,hpBase:100,weaponId:991606,affix:[],type:'MONSTER_ENV_ANIMAL'}", MonsterData.class));
        start();
        assertEquals(0, lib.GoToFlowSuite(77, 2));
        var monster = assertInstanceOf(EntityMonster.class, entity(11));
        var savedWeapon = monster.getWeaponEntity();
        scene.removeEntity(monster);
        assertNull(scene.getEntityById(savedWeapon.getId()));
        scene.addEntity(monster);
        assertSame(savedWeapon, scene.getEntityById(savedWeapon.getId()));
        var unrelated = new EntityWeapon(scene, 991606);
        scene.getWeaponEntities().put(unrelated.getId(), unrelated);
        for (int i = 0; i < 3; i++) {
            var previous = assertInstanceOf(EntityMonster.class, entity(11)).getWeaponEntity();
            assertSame(previous, scene.getWeaponEntities().get(previous.getId()));
            scripts.refreshGroup(instance);
            var next = assertInstanceOf(EntityMonster.class, entity(11)).getWeaponEntity();
            assertNotSame(previous, next);
            assertNull(scene.getEntityById(previous.getId()));
            assertSame(next, scene.getEntityById(next.getId()));
            assertSame(unrelated, scene.getWeaponEntities().get(unrelated.getId()));
            assertEquals(2, scene.getWeaponEntities().size());
        }
        assertEquals(0, lib.GoToFlowSuite(77, 1));
        assertEquals(Set.of(unrelated.getId()), scene.getWeaponEntities().keySet());
        assertEquals(0, scene.kills);
    }

    @Test
    void goToAnotherStagePreservesSharedLivingMonsters() {
        start();
        assertEquals(0, lib.GoToFlowSuite(77, 2));
        var before = assertInstanceOf(EntityMonster.class, entity(11));
        var hp = FightProperty.FIGHT_PROP_CUR_HP;
        float remaining = before.getFightProperty(hp) / 2;
        before.setFightProperty(hp, remaining);
        assertEquals(0, lib.GoToFlowSuite(77, 3));
        assertSame(before, entity(11));
        assertEquals(remaining, before.getFightProperty(hp));
        assertEquals(0, scene.kills);
    }

    @Test
    void explicitRefreshOfCurrentStageAlsoRetiresExtras() {
        start();
        assertEquals(0, call("extra"));
        assertNotNull(entity(22));
        assertTrue(scripts.refreshGroupSuite(77, 1));
        assertEquals(1, instance.getActiveSuiteId());
        assertEquals(101, ((EntityGadget) entity(21)).getState());
        assertNull(entity(22));
        assertNull(entity(11));
        assertEquals(0, scene.kills);
    }

    @Test
    void questRefreshQueuesExactlyOneInitializationEventForEachResultingSuite() {
        start();
        refreshedStages.clear();
        assertTrue(scripts.refreshGroupSuite(77, 3));
        assertTrue(scripts.refreshGroupSuite(77, 0));
        assertTrue(scripts.refreshGroupSuite(77, 1));
        assertFalse(scripts.refreshGroupSuite(77, 99));
        assertEquals(List.of(3, 1, 1), refreshedStages);
    }

    @Test
    void luaRefreshGroupRetiresExtraMembersAndInitializesTheResult() {
        start();
        assertEquals(0, call("extra"));
        assertNotNull(entity(22));
        assertNotNull(entity(11));
        refreshedStages.clear();
        assertEquals(0, call("refresh"));
        assertEquals(List.of(1), refreshedStages);
        assertNull(entity(22));
        assertNull(entity(11));
        assertEquals(101, ((EntityGadget) entity(21)).getState());
        assertEquals(0, scene.kills);
    }

    @Test
    void directGroupRefreshRetiresExtrasWithOrWithoutAnExplicitSuite() {
        start();
        assertEquals(0, call("extra"));
        scripts.refreshGroup(instance);
        assertNull(entity(22));
        assertNull(entity(11));
        assertEquals(0, call("extra"));
        assertEquals(3, scripts.refreshGroup(instance, 3, false));
        assertNull(entity(21));
        assertEquals(9, ((EntityGadget) entity(22)).getState());
        assertEquals(0, scene.kills);
    }
}
