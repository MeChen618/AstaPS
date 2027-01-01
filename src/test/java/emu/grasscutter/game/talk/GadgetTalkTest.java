package emu.grasscutter.game.talk;

import static emu.grasscutter.config.Configuration.SERVER;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.config.ConfigGlobalCombat;
import emu.grasscutter.data.excels.GadgetData;
import emu.grasscutter.data.excels.TalkConfigData;
import emu.grasscutter.game.entity.*;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.world.*;
import emu.grasscutter.scripts.*;
import emu.grasscutter.scripts.constants.EventType;
import emu.grasscutter.scripts.data.ScriptArgs;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(ServerResourceFixture.class)
final class GadgetTalkTest {
    private static final int ID = 992107;
    private final List<ScriptArgs> events = new ArrayList<>();
    private final List<Integer> updates = new ArrayList<>();
    private final List<Integer> progress = new ArrayList<>();
    private final Gson gson = new Gson();
    private TalkConfigData before;
    private GadgetData previous;
    private ConfigGlobalCombat combat;
    private EntityGadget gadget;
    private TestWorld.TestScene scene;
    private TalkManager talks;
    private boolean admit = true;
    private boolean removeOnEvent;

    @BeforeEach
    void setup() {
        var player = new TestWorld.TestPlayer();
        combat = GameData.getConfigGlobalCombat();
        boolean enabled = SERVER.game.enableScriptInBigWorld;
        SERVER.game.enableScriptInBigWorld = false;
        try {
            scene = new TestWorld.TestScene(TestWorld.create(player), 3, SceneType.SCENE_WORLD) {
                private final SceneScriptManager scripts = new SceneScriptManager(this) {
                    @Override public Future<?> callEvent(ScriptArgs args) {
                        events.add(args);
                        if (removeOnEvent) scene.getEntities().remove(gadget.getId());
                        return CompletableFuture.completedFuture(null);
                    }
                };
                @Override public SceneScriptManager getScriptManager() {
                    return scripts == null ? super.getScriptManager() : scripts;
                }
                @Override public void updateEntity(GameEntity entity) {
                    updates.add(entity.toProto().getGadget().getGadgetTalkState());
                }
            };
        } finally {
            SERVER.game.enableScriptInBigWorld = enabled;
        }
        player.setScene(scene);
        previous = GameData.getGadgetDataMap().put(ID,
                gson.fromJson("{id:992107,jsonName:'Test'}", GadgetData.class));
        before = GameData.getTalkConfigDataMap().get(ID);
        gadget = new EntityGadget(scene, ID, new Position());
        gadget.setConfigId(22);
        gadget.setGroupId(81);
        scene.getEntities().put(gadget.getId(), gadget);
        talks = new TalkManager(player, e -> admit, (data, action) -> {},
                (trigger, n) -> progress.add(n));
        bind("22,81", "5");
    }

    private void bind(String marks, String... states) {
        var actions = new ArrayList<String>();
        for (var state : states) actions.add(
                "{type:'TALK_EXEC_SET_GADGET_STATE',param:['" + state + "','','','','']}");
        var data = gson.fromJson("{id:992107,loadType:'TALK_GADGET',extraLoadMarkId:["
                + marks + "],finishExec:[" + String.join(",", actions) + "]}", TalkConfigData.class);
        data.onLoad();
        GameData.getTalkConfigDataMap().put(ID, data);
    }

    @AfterEach
    void restore() {
        if (previous == null) GameData.getGadgetDataMap().remove(ID);
        else GameData.getGadgetDataMap().put(ID, previous);
        if (before == null) GameData.getTalkConfigDataMap().remove(ID);
        else GameData.getTalkConfigDataMap().put(ID, before);
        GameData.setConfigGlobalCombat(combat);
    }

    @Test
    void theMatchedGadgetGetsItsOwnTalkFieldAndAScopedEvent() {
        int initial = gadget.getState();
        talks.triggerTalkAction(ID, gadget.getId());
        assertEquals(List.of(5), updates);
        assertEquals(3, progress.size());
        assertEquals(initial, gadget.getState());
        assertEquals(1, events.size());
        var args = events.getFirst();
        assertEquals(EventType.EVENT_GADGETTALK_DONE, args.type);
        assertEquals(81, args.getGroupId());
        assertEquals("992107", args.getEventSource());
        assertEquals(22, args.param1);
        assertEquals(5, args.param2);
        assertEquals(gadget.getId(), args.source_eid);
    }

    @Test
    void resetIsSilentAndOrderedAfterThePositiveState() {
        bind("22,81", "1", "0");
        talks.triggerTalkAction(ID, gadget.getId());
        assertEquals(List.of(1, 0), updates);
        assertEquals(1, events.size());
        assertEquals(1, events.getFirst().param2);
        assertEquals(0, gadget.toProto().getGadget().getGadgetTalkState());
    }

    @Test
    void immediateEventRemovalCannotInterruptResetOrQuestProgress() {
        bind("22,81", "1", "0");
        removeOnEvent = true;
        talks.triggerTalkAction(ID, gadget.getId());
        assertFalse(scene.getEntities().containsKey(gadget.getId()));
        assertEquals(List.of(1, 0), updates);
        assertEquals(3, progress.size());
        assertEquals(1, events.size());
        assertEquals(1, events.getFirst().param2);
    }

    @Test
    void wrongOrMalformedMarksCannotAdvanceTheQuest() {
        for (var mark : List.of("22,82", "21,81", "22.5,81", "22", "", "22,81,99")) {
            bind(mark, "1");
            talks.triggerTalkAction(ID, gadget.getId());
        }
        assertTrue(progress.isEmpty());
        assertTrue(updates.isEmpty());
        assertTrue(events.isEmpty());
    }

    @Test
    void vetoAndMissingEntityLeaveTheConversationRetryable() {
        admit = false;
        talks.triggerTalkAction(ID, gadget.getId());
        admit = true;
        scene.getEntities().remove(gadget.getId());
        talks.triggerTalkAction(ID, gadget.getId());
        assertTrue(progress.isEmpty());
        scene.getEntities().put(gadget.getId(), gadget);
        talks.triggerTalkAction(ID, gadget.getId());
        assertEquals(1, events.size());
    }

    @Test
    void invalidLaterActionsCannotLeavePartialState() {
        for (var invalid : List.of("-1", "4294967297", "1.5", "")) {
            bind("22,81", "3", invalid);
            talks.triggerTalkAction(ID, gadget.getId());
        }
        assertTrue(progress.isEmpty());
        assertTrue(updates.isEmpty());
    }

    @Test
    void luaStateChangesNeverReportAConversation() {
        var lib = new ScriptLib();
        lib.setSceneScriptManager(scene.getScriptManager());
        try {
            assertEquals(-1, lib.SetGadgetTalkByConfigId(82, 22, 4));
            assertEquals(-1, lib.SetGadgetTalkByConfigId(81, 22, -1));
            assertEquals(0, lib.SetGadgetTalkByConfigId(81, 22, 4));
            assertEquals(0, lib.SetGadgetTalkByConfigId(81, 22, 4));
            assertEquals(List.of(4), updates);
            assertTrue(events.isEmpty());
            assertTrue(progress.isEmpty());
        } finally {
            lib.removeSceneScriptManager();
        }
    }
}
