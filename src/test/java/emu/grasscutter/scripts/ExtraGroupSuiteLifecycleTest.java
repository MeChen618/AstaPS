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
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.world.*;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.scripts.constants.EventType;
import emu.grasscutter.scripts.data.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.luaj.vm2.LuaValue;

@ExtendWith(ServerResourceFixture.class)
final class ExtraGroupSuiteLifecycleTest {
    private static final int GROUP = 78;
    private static final String SCRIPT =
            """
            local p = { x = 1, y = 2, z = 3 }
            init_config = { suite = 1 }
            monsters = {
                {config_id=11,monster_id=991607,pos=p,rot=p,level=1}
            }
            gadgets = {
                {config_id=21,gadget_id=991606,pos=p,rot=p,state=7},
                {config_id=22,gadget_id=991606,pos=p,rot=p,state=7},
                {config_id=23,gadget_id=991606,pos=p,rot=p,state=7}
            }
            regions = {
                {config_id=41,pos=p,shape=1,radius=5},
                {config_id=42,pos=p,shape=1,radius=3},
                {config_id=43,pos=p,shape=1,radius=2}
            }
            triggers = {
                {config_id=51,name="base",event=EventType.EVENT_ENTER_REGION,source="",condition="",action="base",trigger_count=1},
                {config_id=52,name="extra_two",event=EventType.EVENT_GADGET_STATE_CHANGE,source="",condition="",action="extra",trigger_count=1},
                {config_id=53,name="extra_two_b",event=EventType.EVENT_ANY_MONSTER_DIE,source="",condition="",action="extra",trigger_count=1},
                {config_id=54,name="extra_three",event=EventType.EVENT_VARIABLE_CHANGE,source="",condition="",action="extra",trigger_count=1}
            }
            variables = {}
            suites = {
                { monsters={}, gadgets={21}, regions={41}, triggers={"base"}, rand_weight=100 },
                { monsters={11}, gadgets={22}, regions={42}, triggers={"extra_two","extra_two_b"}, rand_weight=100 },
                { monsters={}, gadgets={23}, regions={43}, triggers={"extra_three"}, rand_weight=100 }
            }
            function base(context, evt) return 0 end
            function extra(context, evt) return 0 end
            function add2(context, evt) return ScriptLib.AddExtraGroupSuite(context, 78, 2) end
            function add3(context, evt) return ScriptLib.AddExtraGroupSuite(context, 78, 3) end
            function rem2(context, evt) return ScriptLib.RemoveExtraGroupSuite(context, 78, 2) end
            function kill3(context, evt) return ScriptLib.KillExtraGroupSuite(context, 78, 3) end
            function refresh(context, evt) return ScriptLib.RefreshGroup(context, { group_id = 78, suite = 1 }) end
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
    private boolean enabled;

    private SceneGroup load(String text) throws Exception {
        var path = Files.createTempFile(directory, "extra", ".lua");
        Files.writeString(path, text);
        var loaded = SceneGroup.of(GROUP);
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
        oldGadget =
                GameData.getGadgetDataMap()
                        .put(
                                991606,
                                gson.fromJson("{id:991606,jsonName:'Test'}", GadgetData.class));
        oldMonster =
                GameData.getMonsterDataMap()
                        .put(
                                991607,
                                gson.fromJson(
                                        "{id:991607,hpBase:100,type:'MONSTER_ENV_ANIMAL'}",
                                        MonsterData.class));
        group = load(SCRIPT);
        instance = new SceneGroupInstance(group, player);
        attach();
    }

    private void attach() {
        scene =
                new TestWorld.TestScene(TestWorld.create(player), 3, SceneType.SCENE_WORLD) {
                    @Override
                    public SceneScriptManager getScriptManager() {
                        return scripts == null ? super.getScriptManager() : scripts;
                    }

                    @Override
                    public void broadcastPacket(BasePacket packet) {}

                    @Override
                    public void killEntity(GameEntity target, int attacker) {
                        assertFalse(Thread.holdsLock(this));
                        super.killEntity(target, attacker);
                        getEntities().remove(target.getId());
                    }
                };
        scripts =
                new SceneScriptManager(scene) {
                    @Override
                    public SceneGroup getGroupById(int id) {
                        return id == GROUP ? group : null;
                    }

                    @Override
                    public SceneGroupInstance getGroupInstanceById(int id) {
                        return id == GROUP ? instance : null;
                    }

                    @Override
                    public SceneGroupInstance getCachedGroupInstanceById(int id) {
                        return getGroupInstanceById(id);
                    }

                    @Override
                    public void addEntities(List<? extends GameEntity> entities) {
                        for (var e : entities) scene.getEntities().put(e.getId(), e);
                    }

                    @Override
                    public Future<?> callEvent(ScriptArgs args) {
                        return CompletableFuture.completedFuture(null);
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
        return scene.getEntityByConfigId(id, GROUP);
    }

    private void start() {
        assertEquals(1, scripts.restoreGroup(instance, 0));
    }

    private int call(String name) {
        var function = (LuaValue) group.getBindings().get(name);
        return function.call(ScriptLoader.getScriptLibLua(), LuaValue.NIL).checkint();
    }

    private boolean hasTrigger(int event, String name) {
        return scripts.getTriggersByEvent(event).stream().anyMatch(t -> name.equals(t.getName()));
    }

    @Test
    void refreshRetiresExtraSuiteTriggersEntitiesAndRegions() {
        start();
        assertNotNull(entity(21));
        assertNull(entity(11));
        assertNull(entity(22));
        assertEquals(Set.of(41), scripts.getRegisteredRegionConfigs(GROUP));

        assertEquals(0, call("add2"));
        assertEquals(0, call("add3"));
        assertEquals(Set.of(2, 3), scripts.getExtraGroupSuites(GROUP));
        assertNotNull(entity(11));
        assertNotNull(entity(22));
        assertNotNull(entity(23));
        assertTrue(hasTrigger(EventType.EVENT_GADGET_STATE_CHANGE, "extra_two"));
        assertTrue(hasTrigger(EventType.EVENT_ANY_MONSTER_DIE, "extra_two_b"));
        assertTrue(hasTrigger(EventType.EVENT_VARIABLE_CHANGE, "extra_three"));
        assertEquals(Set.of(41, 42, 43), scripts.getRegisteredRegionConfigs(GROUP));

        assertEquals(0, call("refresh"));
        assertTrue(scripts.getExtraGroupSuites(GROUP).isEmpty());
        assertNotNull(entity(21));
        assertNull(entity(11));
        assertNull(entity(22));
        assertNull(entity(23));
        assertFalse(hasTrigger(EventType.EVENT_GADGET_STATE_CHANGE, "extra_two"));
        assertFalse(hasTrigger(EventType.EVENT_ANY_MONSTER_DIE, "extra_two_b"));
        assertFalse(hasTrigger(EventType.EVENT_VARIABLE_CHANGE, "extra_three"));
        assertTrue(hasTrigger(EventType.EVENT_ENTER_REGION, "base"));
        assertEquals(Set.of(41), scripts.getRegisteredRegionConfigs(GROUP));
        assertEquals(0, scene.kills);
    }

    @Test
    void secondWaveOnlySeesFreshlyAddedExtraSuite() {
        start();
        assertEquals(0, call("add2"));
        assertEquals(0, call("add3"));
        assertEquals(0, call("refresh"));

        assertEquals(0, call("add2"));
        assertEquals(Set.of(2), scripts.getExtraGroupSuites(GROUP));
        assertTrue(hasTrigger(EventType.EVENT_GADGET_STATE_CHANGE, "extra_two"));
        assertTrue(hasTrigger(EventType.EVENT_ANY_MONSTER_DIE, "extra_two_b"));
        assertFalse(hasTrigger(EventType.EVENT_VARIABLE_CHANGE, "extra_three"));
        assertNotNull(entity(11));
        assertNotNull(entity(22));
        assertNull(entity(23));
    }

    @Test
    void removeAndKillUntrackExtraSuites() {
        start();
        assertEquals(0, call("add2"));
        assertEquals(0, call("add3"));

        assertEquals(0, call("rem2"));
        assertEquals(Set.of(3), scripts.getExtraGroupSuites(GROUP));
        assertNull(entity(11));
        assertNull(entity(22));
        assertFalse(hasTrigger(EventType.EVENT_GADGET_STATE_CHANGE, "extra_two"));
        assertFalse(hasTrigger(EventType.EVENT_ANY_MONSTER_DIE, "extra_two_b"));
        assertTrue(hasTrigger(EventType.EVENT_VARIABLE_CHANGE, "extra_three"));

        assertEquals(0, call("kill3"));
        assertTrue(scripts.getExtraGroupSuites(GROUP).isEmpty());
        assertNull(entity(23));
        assertFalse(hasTrigger(EventType.EVENT_VARIABLE_CHANGE, "extra_three"));

        assertEquals(0, call("refresh"));
        assertNotNull(entity(21));
        assertTrue(hasTrigger(EventType.EVENT_ENTER_REGION, "base"));
    }

    @Test
    void restoreRetiresRuntimeExtrasAndKeepsSavedSuite() {
        start();
        assertEquals(0, call("add2"));
        assertNotNull(entity(11));
        assertNotNull(entity(22));

        assertEquals(1, scripts.restoreGroup(instance, 0));
        assertTrue(scripts.getExtraGroupSuites(GROUP).isEmpty());
        assertNotNull(entity(21));
        assertNull(entity(11));
        assertNull(entity(22));
        assertFalse(hasTrigger(EventType.EVENT_GADGET_STATE_CHANGE, "extra_two"));
        assertTrue(hasTrigger(EventType.EVENT_ENTER_REGION, "base"));
    }
}
