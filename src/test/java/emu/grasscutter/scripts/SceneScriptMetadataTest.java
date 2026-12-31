package emu.grasscutter.scripts;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.GadgetData;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.entity.GameEntity;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.game.world.TestWorld;
import emu.grasscutter.scripts.constants.GroupKillPolicy;
import emu.grasscutter.scripts.data.SceneGadget;
import emu.grasscutter.scripts.data.SceneGroup;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

@ExtendWith(ServerResourceFixture.class)
final class SceneScriptMetadataTest {
    private static final int ID = 70360011;
    private final SceneGroup caller = SceneGroup.of(133106134);
    private final SceneGroup target = SceneGroup.of(133106492);
    private final List<GameEntity> killed = new ArrayList<>();
    private final ScriptLib lib = new ScriptLib();
    private GadgetData previous;
    private EntityGadget remote;
    private TestWorld.TestScene scene;

    @BeforeEach
    void setup() {
        var config = Grasscutter.getConfig().server.game;
        boolean enabled = config.enableScriptInBigWorld;
        config.enableScriptInBigWorld = false;
        try {
            scene = new TestWorld.TestScene(
                    TestWorld.create(new TestWorld.TestPlayer()), 3, SceneType.SCENE_WORLD) {
                @Override
                public void killEntity(GameEntity entity, int attackerId) {
                    killed.add(entity);
                }
            };
        } finally {
            config.enableScriptInBigWorld = enabled;
        }
        previous = GameData.getGadgetDataMap().put(
                ID, new Gson().fromJson("{id:70360011,jsonName:'Test'}", GadgetData.class));
        lib.setSceneScriptManager(new SceneScriptManager(scene) {
            @Override
            public SceneGroup getGroupById(int groupId) {
                return groupId == target.id ? target : null;
            }
        });
        lib.setCurrentGroup(caller);
        // A duplicate config ID makes a lookup in the calling group observable.
        spawn(caller);
        remote = spawn(target);
    }

    private EntityGadget spawn(SceneGroup group) {
        var meta = new SceneGadget();
        meta.config_id = 492005;
        meta.gadget_id = ID;
        group.gadgets = Map.of(meta.config_id, meta);
        var entity = new EntityGadget(scene, ID, new Position());
        entity.setGroupId(group.id);
        entity.setConfigId(meta.config_id);
        entity.setMetaGadget(meta);
        scene.getEntities().put(entity.getId(), entity);
        return entity;
    }

    @AfterEach
    void restore() {
        lib.removeCurrentGroup();
        lib.removeSceneScriptManager();
        if (previous == null) GameData.getGadgetDataMap().remove(ID);
        else GameData.getGadgetDataMap().put(ID, previous);
    }

    @Test
    void explicitListUsesTheRequestedGroup() {
        var args = new LuaTable();
        args.set("group_id", target.id);
        args.set("monsters", new LuaTable());
        args.set("gadgets", LuaValue.listOf(new LuaValue[] {LuaValue.valueOf(492005)}));
        assertEquals(0, lib.KillGroupEntity(args));
        assertEquals(1, killed.size());
        assertSame(remote, killed.getFirst());
    }

    @Test
    void gadgetPolicyUsesTheRequestedGroup() {
        var args = new LuaTable();
        args.set("group_id", target.id);
        args.set("kill_policy", GroupKillPolicy.GROUP_KILL_GADGET.ordinal());
        assertEquals(0, lib.KillGroupEntity(args));
        assertEquals(1, killed.size());
        assertSame(remote, killed.getFirst());
    }

    @Test
    void gadgetCarriesTheAuthoredMarkOnlyWhenPresent() {
        assertEquals(0, remote.toProto().getGadget().getMarkFlag());
        remote.getMetaGadget().mark_flag = 2;
        assertEquals(2, remote.toProto().getGadget().getMarkFlag());
        remote.setMetaGadget(null);
        assertEquals(0, remote.toProto().getGadget().getMarkFlag());
    }
}
