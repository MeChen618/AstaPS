package emu.grasscutter.scripts;

import static emu.grasscutter.config.Configuration.SERVER;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.config.ConfigGlobalCombat;
import emu.grasscutter.data.excels.GadgetData;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.entity.gadget.GadgetWorktop;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.world.*;
import emu.grasscutter.scripts.data.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(ServerResourceFixture.class)
final class ScriptGroupContextTest {
    private static final int GADGET = 992183;
    private final ScriptLib lib = new ScriptLib();
    private final List<ScriptArgs> events = new ArrayList<>();
    private final List<Integer> suiteCalls = new ArrayList<>();
    private final SceneGroup group = new SceneGroup();
    private SceneScriptManager manager;
    private TestWorld.TestScene scene;
    private EntityGadget local;
    private EntityGadget neighbor;
    private GadgetData original;
    private ConfigGlobalCombat combat;

    @BeforeEach
    void setup() {
        combat = GameData.getConfigGlobalCombat();
        original = GameData.getGadgetDataMap().put(GADGET,
                new Gson().fromJson("{id:992183,jsonName:'Test'}", GadgetData.class));
        var player = new TestWorld.TestPlayer();
        group.id = 71;
        group.monsters = Map.of();
        group.suites = List.of(new SceneSuite());
        var instance = new SceneGroupInstance(group, player);
        instance.setActiveSuiteId(1);
        boolean enabled = SERVER.game.enableScriptInBigWorld;
        SERVER.game.enableScriptInBigWorld = false;
        try {
            scene = new TestWorld.TestScene(TestWorld.create(player), 3, SceneType.SCENE_WORLD);
            manager = new SceneScriptManager(scene) {
                @Override public Future<?> callEvent(ScriptArgs args) {
                    events.add(args);
                    return CompletableFuture.completedFuture(null);
                }
                @Override public SceneGroup getGroupById(int id) {
                    return id == group.id ? group : null;
                }
                @Override public SceneGroupInstance getGroupInstanceById(int id) {
                    return id == group.id ? instance : null;
                }
                @Override public SceneGroupInstance getCachedGroupInstanceById(int id) {
                    return null;
                }
                @Override public void addGroupSuite(SceneGroupInstance owner, SceneSuite suite) {
                    assertSame(group.suites.get(0), suite);
                    suiteCalls.add(owner.getGroupId());
                }
                @Override public void removeGroupSuite(SceneGroup owner, SceneSuite suite) {
                    assertSame(group.suites.get(0), suite);
                    suiteCalls.add(-owner.id);
                }
            };
        } finally {
            SERVER.game.enableScriptInBigWorld = enabled;
        }
        lib.setSceneScriptManager(manager);
        lib.setCurrentGroup(group);
        local = worktop(71);
        neighbor = worktop(72);
    }

    private EntityGadget worktop(int groupId) {
        var gadget = new EntityGadget(scene, GADGET, new Position(), null, new GadgetWorktop(null));
        gadget.setGroupId(groupId);
        gadget.setConfigId(12);
        scene.getEntities().put(gadget.getId(), gadget);
        return gadget;
    }

    private Set<Integer> options(EntityGadget gadget) {
        return ((GadgetWorktop) gadget.getContent()).getWorktopOptions();
    }

    @AfterEach
    void restore() {
        lib.removeCurrentGroup();
        lib.removeSceneScriptManager();
        if (original == null) GameData.getGadgetDataMap().remove(GADGET);
        else GameData.getGadgetDataMap().put(GADGET, original);
        GameData.setConfigGlobalCombat(combat);
    }

    @Test
    void zeroSelectsOnlyTheInvokingGroupsWorktop() {
        assertEquals(0, lib.SetWorktopOptionsByGroupId(0, 12, new int[] {99}));
        assertEquals(Set.of(99), options(local));
        assertTrue(options(neighbor).isEmpty());
        assertEquals(0, lib.SetWorktopOptionsByGroupId(72, 12, new int[] {99}));
        assertEquals(0, lib.DelWorktopOptionByGroupId(0, 12, 99));
        assertTrue(options(local).isEmpty());
        assertEquals(Set.of(99), options(neighbor));
    }

    @Test
    void zeroDoesNotSelectAnUngroupedEntityWithoutAContext() {
        var orphan = worktop(0);
        lib.removeCurrentGroup();
        assertEquals(1, lib.SetWorktopOptionsByGroupId(0, 12, new int[] {99}));
        assertTrue(options(orphan).isEmpty());
        assertFalse(lib.CheckIsInGroup(0, 12));
        assertEquals(-1, lib.GetGadgetStateByConfigId(0, 12));
        assertEquals(-1, lib.SetGroupVariableValueByGroup("key", 1, 0));
        assertEquals(1, lib.AddExtraGroupSuite(0, 1));
        assertTrue(events.isEmpty());
        assertEquals(0, lib.SetWorktopOptionsByGroupId(72, 12, new int[] {99}));
        assertEquals(Set.of(99), options(neighbor));
    }

    @Test
    void variableWritesAndEventsUseTheSameGroup() {
        assertEquals(0, lib.SetGroupVariableValueByGroup("key", 5, 0));
        assertEquals(0, lib.ChangeGroupVariableValueByGroup("key", 2, 0));
        assertEquals(7, lib.GetGroupVariableValueByGroup("key", 71));
        assertEquals(7, lib.GetGroupVariableValueByGroup("key", 0));
        assertEquals(0, lib.GetGroupVariableValueByGroup("key", 72));
        assertTrue(manager.getVariables(0).isEmpty());
        assertEquals(List.of(71, 71), events.stream().map(e -> e.group_id).toList());
        assertEquals(5, events.get(1).param2);
        assertEquals(7, events.get(1).param1);
    }

    @Test
    void extraSuitesAndCurrentStageUseTheSameInstance() {
        assertEquals(1, lib.GetGroupSuite(0));
        assertEquals(0, lib.AddExtraGroupSuite(0, 1));
        assertEquals(1, lib.AddExtraGroupSuite(0, 2));
        assertEquals(1, lib.RemoveExtraGroupSuite(72, 1));
        assertEquals(0, lib.RemoveExtraGroupSuite(0, 1));
        assertEquals(List.of(71, -71), suiteCalls);
    }

    @Test
    void removalStillRequiresMatchingTypeAndGroup() {
        assertTrue(lib.CheckIsInGroup(0, 12));
        assertEquals(1, lib.RemoveEntityByConfigId(0, -1, 12));
        assertEquals(0, lib.RemoveEntityByConfigId(0, local.getEntityType().getValue(), 12));
        assertFalse(lib.CheckIsInGroup(0, 12));
        assertTrue(lib.CheckIsInGroup(72, 12));
    }

    @Test
    void gadgetStateAndInteractionRespectTheSelectedGroup() {
        int otherState = neighbor.getState();
        assertEquals(0, lib.SetGroupGadgetStateByConfigId(0, 12, 201));
        assertEquals(201, lib.GetGadgetStateByConfigId(0, 12));
        assertEquals(otherState, lib.GetGadgetStateByConfigId(72, 12));
        boolean otherEnabled = neighbor.isInteractEnabled();
        assertEquals(0, lib.SetGadgetEnableInteract(0, 12, false));
        assertFalse(local.isInteractEnabled());
        assertEquals(otherEnabled, neighbor.isInteractEnabled());
        assertEquals(0, lib.SetGadgetEnableInteract(0, 12, true));
        assertTrue(local.isInteractEnabled());
    }

    @Test
    void nestedCallbacksRestoreTheOuterGroup() {
        var other = new SceneGroup();
        other.id = 72;
        lib.withEntityContext(neighbor, other, () -> lib.SetWorktopOptionsByGroupId(0, 12, new int[] {2}));
        assertEquals(0, lib.SetWorktopOptionsByGroupId(0, 12, new int[] {1}));
        assertEquals(Set.of(1), options(local));
        assertEquals(Set.of(2), options(neighbor));
    }
}
