package emu.grasscutter.game.world;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.config.ConfigContainer.VisionOptions;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.config.ConfigGlobalCombat;
import emu.grasscutter.data.excels.GadgetData;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.scripts.ScriptLib;
import emu.grasscutter.scripts.constants.ScriptGadgetState;
import emu.grasscutter.scripts.data.*;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(ServerResourceFixture.class)
final class DomainControllerVisibilityTest {
    private static final int ID = 70350044;
    private final SceneGroup group = SceneGroup.of(240400007);
    private final SceneGadget config = new SceneGadget();
    private ConfigGlobalCombat previousCombat;
    private boolean previousGuard;
    private VisionOptions previousSuper;
    private GadgetData previous;
    private TestWorld.TestPlayer player;
    private Scene scene;
    private EntityGadget controller;

    @BeforeEach
    void setup() {
        var game = Grasscutter.getConfig().server.game;
        previousGuard = game.gameOptions.isPreventEntityError;
        previousSuper = game.visionOptions[3];
        game.gameOptions.isPreventEntityError = true;
        game.visionOptions[3] = new VisionOptions("VISION_LEVEL_SUPER", 4000, 1000);
        previousCombat = GameData.getConfigGlobalCombat();
        previous = GameData.getGadgetDataMap().put(ID, new Gson().fromJson(
                "{id:70350044,visionLevel:'VISION_LEVEL_SUPER',"
                        + "jsonName:'SceneObj_Gear_Other_DungeonThunder_Controller'}",
                GadgetData.class));
        player = new TestWorld.TestPlayer();
        scene = new TestWorld.TestScene(TestWorld.create(player), 40400, SceneType.SCENE_DUNGEON) {
            // Model a skipped coarse cell without loading any scripts or writing group saves.
            @Override public Set<Integer> getPlayerActiveGroups(Player p) { return Set.of(); }
            @Override public void unloadGroup(SceneBlock block, int id) {
                getLoadedGroups().removeIf(g -> g.id == id);
                getEntities().values().removeIf(e -> e.getGroupId() == id);
            }
            @Override public void broadcastPacket(BasePacket packet) {}
        };
        player.setScene(scene);
        scene.getPlayers().add(player);
        config.config_id = 14;
        config.gadget_id = ID;
        group.gadgets = Map.of(config.config_id, config);
        scene.getLoadedGroups().add(group);
        controller = new EntityGadget(scene, ID, new Position());
        controller.setMetaGadget(config);
        controller.setConfigId(config.config_id);
        controller.setGroupId(group.id);
        scene.getEntities().put(controller.getId(), controller);
    }

    @AfterEach
    void restore() {
        var game = Grasscutter.getConfig().server.game;
        game.gameOptions.isPreventEntityError = previousGuard;
        game.visionOptions[3] = previousSuper;
        if (previous == null) GameData.getGadgetDataMap().remove(ID);
        else GameData.getGadgetDataMap().put(ID, previous);
        GameData.setConfigGlobalCombat(previousCombat);
    }

    @Test
    void startAndSettlementCanReachTheSameControllerAcrossVisibilityTicks() {
        player.getPosition().set(0f, 0f, 28f);
        var lib = new ScriptLib();
        lib.setSceneScriptManager(scene.getScriptManager());
        try {
            for (int state : new int[] {ScriptGadgetState.GearStart, ScriptGadgetState.Default}) {
                scene.checkGroups();
                assertTrue(scene.getLoadedGroups().contains(group));
                assertEquals(0, lib.SetGroupGadgetStateByConfigId(group.id, 14, state));
                assertEquals(state, controller.getState());
            }
        } finally {
            lib.removeSceneScriptManager();
        }
    }

    @Test
    void distanceUsesTheLiveGadgetAndAnyPlayerInTheDomain() {
        player.getPosition().set(400f, 0f, 400f);
        var guest = new TestWorld.TestPlayer();
        guest.setScene(scene);
        guest.getPosition().set(0f, 0f, 500f);
        scene.getPlayers().add(guest);
        scene.checkGroups();
        assertTrue(scene.getLoadedGroups().contains(group));
        controller.getPosition().set(0f, 0f, -1f);
        scene.checkGroups();
        assertFalse(scene.getLoadedGroups().contains(group));
    }

    @Test
    void doesNotKeepAnEmptyGroupOrLoadItAgain() {
        scene.getEntities().clear();
        scene.checkGroups();
        scene.checkGroups();
        assertTrue(scene.getLoadedGroups().isEmpty());
    }

    @Test
    void doesNotPinOtherEntitiesAlongsideTheController() {
        group.gadgets = Map.of(14, config, 15, new SceneGadget());
        scene.checkGroups();
        assertTrue(scene.getLoadedGroups().isEmpty());
    }

    @Test
    void doesNotExtendAConfiguredShorterRange() {
        Grasscutter.getConfig().server.game.visionOptions[3].visionRange = 30;
        player.getPosition().set(31f, 0f, 0f);
        scene.checkGroups();
        assertTrue(scene.getLoadedGroups().isEmpty());
    }

    @Test
    void aDisabledGuardLeavesOrdinaryVisibilityInCharge() {
        Grasscutter.getConfig().server.game.gameOptions.isPreventEntityError = false;
        scene.checkGroups();
        assertTrue(scene.getLoadedGroups().isEmpty());
    }

    @Test
    void anExplicitNearbyOverrideDoesNotUseTheSuperFallback() {
        config.vision_level = 4;
        scene.checkGroups();
        assertTrue(scene.getLoadedGroups().isEmpty());
    }
}
