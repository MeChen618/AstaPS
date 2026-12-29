package emu.grasscutter.scripts;

import static emu.grasscutter.config.Configuration.SERVER;
import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.config.ConfigGlobalCombat;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.world.TestWorld;
import emu.grasscutter.game.avatar.Avatar;
import emu.grasscutter.game.entity.EntityAvatar;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.player.TeamManager;
import emu.grasscutter.game.world.Scene;
import emu.grasscutter.net.proto.ClientScriptEventNotifyOuterClass.ClientScriptEventNotify;
import emu.grasscutter.scripts.constants.EventType;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.recv.HandlerClientScriptEventNotify;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import emu.grasscutter.scripts.data.SceneGroup;
import emu.grasscutter.scripts.data.ScriptArgs;
import org.luaj.vm2.lib.TwoArgFunction;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.luaj.vm2.*;

@ExtendWith(ServerResourceFixture.class)
final class SceneCallContextTest {
    private boolean enabled;
    private ConfigGlobalCombat combat;
    private TestWorld.TestScene scene;
    private final Recipient host = new Recipient(7001);
    private final Recipient guest = new Recipient(7002);
    private ScriptLib lib;

    @BeforeEach
    void setup() throws Exception {
        combat = GameData.getConfigGlobalCombat();
        enabled = SERVER.game.enableScriptInBigWorld;
        ScriptLoader.init();
        SERVER.game.enableScriptInBigWorld = false;
        scene = new TestWorld.TestScene(TestWorld.create(host), 3, SceneType.SCENE_WORLD);
        scene.getPlayers().add(host);
        host.setScene(scene);
        guest.setScene(scene);
        lib = ScriptLoader.getScriptLib();
        lib.setSceneScriptManager(scene.getScriptManager());
    }

    @AfterEach
    void restore() {
        lib.removeSceneScriptManager();
        GameData.setConfigGlobalCombat(combat);
        SERVER.game.enableScriptInBigWorld = enabled;
    }

    private static final class Recipient extends TestWorld.TestPlayer {
        private final TeamManager team = new TeamManager(this);
        Recipient(int uid) { setUid(uid); }
        @Override public TeamManager getTeamManager() { return team; }
    }

    private LuaValue context(int group, int source, int target) {
        var event = new ScriptArgs(group, 1).setSourceEntityId(source).setTargetEntityId(target);
        return scene.getScriptManager().safetyCall("check", new TwoArgFunction() {
            @Override
            public LuaValue call(LuaValue context, LuaValue args) {
                assertSame(event, args.touserdata());
                return context;
            }
        }, CoerceJavaToLua.coerce(event), SceneGroup.of(group));
    }

    private int avatar(Player player) {
        var entity = new EntityAvatar(scene, new Avatar()) {
            @Override public Player getPlayer() { return player; }
        };
        scene.getEntities().put(entity.getId(), entity);
        return entity.getId();
    }

    @Test
    void soloSnapshotKeepsTheActualJavaReceiverAndEventIds() {
        var call = context(81, 91, 92);
        assertSame(lib, call.touserdata());
        assertEquals(7001, call.get("uid").checkint());
        assertEquals(7001, call.get("owner_uid").checkint());
        assertEquals(81, call.get("group_id").checkint());
        assertEquals(91, call.get("source_entity_id").checkint());
        assertEquals(92, call.get("target_entity_id").checkint());
        assertEquals(7001, call.get("GetSceneUidList").call(call).get(1).checkint());
    }

    @Test
    void guestEnteringARegionIsNotTheOwner() {
        scene.getPlayers().add(guest);
        int id = avatar(guest);
        var call = context(82, 0, id);
        assertEquals(7002, call.get("uid").checkint());
        assertEquals(7001, call.get("owner_uid").checkint());
        assertEquals(7002, context(83, id, 0).get("uid").checkint());
    }

    @Test
    void ambiguousAndMissingParticipantsDoNotInheritTheLastUser() {
        scene.getPlayers().add(guest);
        int first = avatar(host);
        int second = avatar(guest);
        var previous = context(84, 0, second);
        assertEquals(0, context(85, first, second).get("uid").checkint());
        assertEquals(0, context(86, 0, 0).get("uid").checkint());
        scene.getPlayers().remove(guest);
        assertEquals(0, context(87, 0, second).get("uid").checkint());
        assertEquals(7002, previous.get("uid").checkint());
        assertEquals(84, previous.get("group_id").checkint());
    }

    @Test
    void delayedRegionExitDoesNotBecomeAnEventForTheRemainingHost() {
        int departed = avatar(guest);
        scene.getEntities().remove(departed);
        var event = new ScriptArgs(87, EventType.EVENT_LEAVE_REGION)
                .setTargetEntityId(departed);
        var call = new SceneCallContext(ScriptLoader.getScriptLibLua(), scene, 87, event);
        assertEquals(0, call.get("uid").checkint());
    }

    @Test
    void transferringSceneMembersDoNotReceiveLateCallbacks() {
        scene.getPlayers().add(guest);
        guest.setScene(null);
        assertEquals(0, context(88, 0, avatar(guest)).get("uid").checkint());
    }

    @Test
    void clientEventsUseTheCurrentSessionParticipantEvenIfTheTargetIsTheHost() {
        scene.getPlayers().add(guest);
        var event = new ScriptArgs(89, EventType.EVENT_CLIENT_EXECUTE)
                .setTargetEntityId(avatar(host)).setCallerUid(guest.getUid());
        var receiver = ScriptLoader.getScriptLibLua();
        assertEquals(guest.getUid(), new SceneCallContext(receiver, scene, 89, event).get("uid").checkint());
        scene.getPlayers().remove(guest);
        assertEquals(0, new SceneCallContext(receiver, scene, 89, event).get("uid").checkint());
    }

    @Test
    void aQueuedRegionEventSurvivesAnAvatarSwapButNotDeparture() {
        scene.getPlayers().add(guest);
        int oldId = avatar(guest);
        var previous = (EntityAvatar) scene.getEntities().remove(oldId);
        guest.getTeamManager().getActiveTeam().add(previous);
        var receiver = ScriptLoader.getScriptLibLua();
        for (var type : new int[] {EventType.EVENT_ENTER_REGION, EventType.EVENT_LEAVE_REGION}) {
            var event = new ScriptArgs(90, type).setTargetEntityId(oldId);
            assertEquals(7002, new SceneCallContext(receiver, scene, 90, event).get("uid").checkint());
            scene.getPlayers().remove(guest);
            assertEquals(0, new SceneCallContext(receiver, scene, 90, event).get("uid").checkint());
            scene.getPlayers().add(guest);
        }
    }

    @Test
    void clientNotifyPreservesThePlayerWhoSentIt() throws Exception {
        scene.getPlayers().add(guest);
        var captured = new AtomicReference<ScriptArgs>();
        var scripts = new SceneScriptManager(scene) {
            @Override public Future<?> callEvent(ScriptArgs args) {
                captured.set(args);
                return CompletableFuture.completedFuture(null);
            }
        };
        var field = Scene.class.getDeclaredField("scriptManager");
        field.setAccessible(true);
        field.set(scene, scripts);
        var session = new GameSession(null);
        session.setPlayer(guest);
        var payload = ClientScriptEventNotify.newBuilder()
                .setEventType(EventType.EVENT_CLIENT_EXECUTE)
                .setTargetEntityId(avatar(host)).build().toByteArray();
        new HandlerClientScriptEventNotify().handle(session, new byte[0], payload);
        assertEquals(7002, captured.get().getCallerUid());
        var ctx = new SceneCallContext(ScriptLoader.getScriptLibLua(), scene, 0, captured.get());
        assertEquals(7002, ctx.get("uid").checkint());
    }

    @Test
    void aPartyEditDuringRegionLookupCannotInvalidateTheCallback() {
        scene.getPlayers().add(guest);
        var team = guest.getTeamManager().getActiveTeam();
        var replace = new java.util.concurrent.atomic.AtomicBoolean();
        var target = new EntityAvatar(scene, new Avatar());
        team.add(new EntityAvatar(scene, new Avatar()) {
            @Override public int getId() {
                if (replace.compareAndSet(true, false)) {
                    // Reproduce a roster change between two lookups without a timing race.
                    team.clear();
                    team.add(this);
                    team.add(target);
                }
                return super.getId();
            }
        });
        team.add(target);
        replace.set(true);
        var event = new ScriptArgs(88, EventType.EVENT_LEAVE_REGION)
                .setTargetEntityId(target.getId());
        var ctx = new SceneCallContext(ScriptLoader.getScriptLibLua(), scene, 88, event);
        assertFalse(replace.get());
        assertEquals(guest.getUid(), ctx.get("uid").checkint());
    }
}
