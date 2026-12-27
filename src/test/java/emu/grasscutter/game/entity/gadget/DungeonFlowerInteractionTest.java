package emu.grasscutter.game.entity.gadget;

import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.GadgetData;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.entity.gadget.chest.BossChestInteractHandler;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.systems.TestPlayers;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.game.world.TestWorld;
import emu.grasscutter.game.world.World;
import emu.grasscutter.game.world.WorldDataSystem;
import emu.grasscutter.net.proto.GadgetInteractReqOuterClass.GadgetInteractReq;
import emu.grasscutter.net.proto.InterOpTypeOuterClass.InterOpType;
import emu.grasscutter.net.proto.ResinCostTypeOuterClass.ResinCostType;
import emu.grasscutter.scripts.data.SceneBossChest;
import emu.grasscutter.scripts.data.SceneGadget;
import emu.grasscutter.server.game.GameServer;
import emu.grasscutter.utils.JsonUtils;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(ServerResourceFixture.class)
final class DungeonFlowerInteractionTest {
    private static final int ID = 99000036;
    private static final String FLOWER = "SceneObj_Chest_Flora";
    private final List<Boolean> claims = new ArrayList<>();
    private boolean originalMode;
    private GadgetData previous;
    private Player player;
    private EntityGadget flower;
    private GadgetChest chest;
    private WorldDataSystem handlers;
    private boolean allowClaim;

    @BeforeEach
    void setup() throws Exception {
        originalMode = Grasscutter.getConfig().server.game.enableScriptInBigWorld;
        Grasscutter.getConfig().server.game.enableScriptInBigWorld = false;
        var server = TestPlayers.server();
        handlers = new WorldDataSystem(server);
        var field = GameServer.class.getDeclaredField("worldDataSystem");
        field.setAccessible(true);
        field.set(server, handlers);
        player = new TestPlayers.TestPlayer(server, 42);
        var world = new World(player);
        player.setWorld(world);
        var scene = new TestWorld.TestScene(world, 20025, SceneType.SCENE_DUNGEON);
        scene.getPlayers().add(player);
        player.setScene(scene);
        previous = GameData.getGadgetDataMap().put(ID, JsonUtils.decode(
                "{\"id\":" + ID + ",\"type\":\"Chest\",\"jsonName\":\"" + FLOWER + "\"}",
                GadgetData.class));
        flower = new EntityGadget(scene, ID, new Position(player.getPosition()));
        var meta = new SceneGadget();
        meta.boss_chest = new SceneBossChest();
        meta.boss_chest.resin = 60;
        meta.drop_tag = "test_boss";
        flower.setMetaGadget(meta);
        chest = new GadgetChest(flower);
        assertInstanceOf(BossChestInteractHandler.class, handlers.getChestInteractHandlerMap().get(FLOWER));
        handlers.getChestInteractHandlerMap().put(FLOWER, new BossChestInteractHandler() {
            @Override
            public boolean onInteract(GadgetChest chest, Player player, boolean condensed) {
                claims.add(condensed);
                return allowClaim;
            }
        });
        Grasscutter.getConfig().server.game.enableScriptInBigWorld = true;
    }

    @AfterEach
    void restore() {
        Grasscutter.getConfig().server.game.enableScriptInBigWorld = originalMode;
        if (previous == null) GameData.getGadgetDataMap().remove(ID);
        else GameData.getGadgetDataMap().put(ID, previous);
    }

    private GadgetInteractReq.Builder request(InterOpType type) {
        return GadgetInteractReq.newBuilder().setGadgetEntityId(flower.getId()).setOpType(type);
    }

    @Test
    void bothModesDelegateOnlyTheFinishAndPreservePaymentChoiceOnRetry() {
        var finish = request(InterOpType.InterOpType_INTER_OP_FINISH);
        for (boolean scripted : List.of(true, false)) {
            Grasscutter.getConfig().server.game.enableScriptInBigWorld = scripted;
            claims.clear();
            chest.onInteract(player, request(InterOpType.InterOpType_INTER_OP_START).build());
            assertTrue(claims.isEmpty());
            chest.onInteract(player, finish.build());
            chest.onInteract(player, finish.clone().setResinCostType(ResinCostType.ResinCostType_CONDENSE).build());
            assertEquals(List.of(false, true), claims);
            assertNotEquals(102, flower.getState());
        }
    }

    @Test
    void successfulClaimCannotBeRepeated() {
        allowClaim = true;
        var finish = request(InterOpType.InterOpType_INTER_OP_FINISH).build();
        chest.onInteract(player, finish);
        chest.onInteract(player, finish);
        assertEquals(List.of(false), claims);
        assertEquals(102, flower.getState());
    }

    @Test
    void noClaimForMissingOrMismatchedTarget() {
        chest.onInteract(player, GadgetInteractReq.getDefaultInstance());
        chest.onInteract(player, request(InterOpType.InterOpType_INTER_OP_FINISH)
                .setGadgetEntityId(flower.getId() + 1).build());
        assertTrue(claims.isEmpty());
    }

    @Test
    void missingBossHandlerMustNotFallThroughToOrdinaryLoot() {
        handlers.getChestInteractHandlerMap().remove(FLOWER);
        chest.onInteract(player, request(InterOpType.InterOpType_INTER_OP_FINISH).build());
        assertTrue(claims.isEmpty());
        assertNotEquals(102, flower.getState());
    }
}
