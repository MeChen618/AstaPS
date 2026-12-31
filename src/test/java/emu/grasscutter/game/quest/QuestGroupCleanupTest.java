package emu.grasscutter.game.quest;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.game.world.TestWorld;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(ServerResourceFixture.class)
final class QuestGroupCleanupTest {
    private static final String REMOVE =
            "{type:'QUEST_EXEC_UNREGISTER_DYNAMIC_GROUP',param:['133003798']}";
    private final Gson gson = new Gson();
    private final GameMainQuest parent = new GameMainQuest(new TestWorld.TestPlayer(), 70011);

    private GameQuest step(int id, int order, int previous, String actions) {
        var data = gson.fromJson("""
                {subId:%d,mainId:70011,order:%d,guide:{guideScene:3},beginExec:[],failExec:[],
                 acceptCondComb:'LOGIC_NONE',acceptCond:[{type:'QUEST_COND_STATE_EQUAL',param:[%d,3]}],
                 finishCondComb:'LOGIC_NONE',failCond:[],
                 finishCond:[{type:'QUEST_CONTENT_LUA_NOTIFY',param:[0,0],param_str:'133003798',count:0}],
                 finishExec:[%s]}
                """.formatted(id, order, previous, actions), QuestData.class);
        var child = new GameQuest(parent, data);
        parent.getChildQuests().put(id, child);
        return child;
    }

    private GameQuest active() {
        step(7001101, 1, 0, "").setState(QuestState.QUEST_STATE_FINISHED);
        var active = step(7001102, 2, 7001101, "");
        active.setState(QuestState.QUEST_STATE_UNFINISHED);
        return active;
    }

    @Test
    void aZeroCountSignalCanUseItsImmediateSuccessorsCleanup() {
        var task = active();
        var next = step(7001103, 3, 7001102, REMOVE);
        assertTrue(WorldQuestGroups.matches(task.getQuestData()));
        assertTrue(WorldQuestGroups.canLoad(task));
        assertEquals(QuestState.QUEST_STATE_UNFINISHED, task.getState());
        assertEquals(QuestState.QUEST_STATE_UNSTARTED, next.getState());
        assertEquals(0, task.getQuestData().getFinishCond().getFirst().getCount());
    }

    @Test
    void missingWrongOrCompletedCleanupCannotAuthorizeALoad() {
        var task = active();
        assertFalse(WorldQuestGroups.canLoad(task));
        step(7001103, 3, 7001102, REMOVE.replace("3798", "3799"));
        assertFalse(WorldQuestGroups.canLoad(task));
        step(7001103, 3, 7001102, REMOVE).setState(QuestState.QUEST_STATE_FINISHED);
        assertFalse(WorldQuestGroups.canLoad(task));
    }

    @Test
    void noncontiguousOrUnrelatedStepsAreNotAPath() {
        var task = active();
        step(7001103, 3, 7001101, REMOVE);
        assertFalse(WorldQuestGroups.canLoad(task));
        step(7001103, 4, 7001102, REMOVE);
        assertFalse(WorldQuestGroups.canLoad(task));
        step(7001103, 3, 7001102, REMOVE);
        parent.getChildQuestById(7001101).setState(QuestState.QUEST_STATE_UNFINISHED);
        assertFalse(WorldQuestGroups.canLoad(task));
    }

    @Test
    void independentActionsArePreservedButDuplicateTeardownIsRejected() {
        var task = active();
        var next = step(7001103, 3, 7001102, REMOVE + "," + REMOVE.replace("3798", "3794"));
        assertTrue(WorldQuestGroups.canLoad(task));
        assertEquals(2, next.getQuestData().getFinishExec().size());
        step(7001103, 3, 7001102, REMOVE + "," + REMOVE);
        assertFalse(WorldQuestGroups.canLoad(task));
    }

    @Test
    void theNpcGroupNeedsItsExactTalkAndFlag() {
        var data = gson.fromJson("""
                {subId:7104109,mainId:71041,order:10,guide:{guideScene:6},beginExec:[],failExec:[],
                 acceptCondComb:'LOGIC_NONE',acceptCond:[{type:'QUEST_COND_STATE_EQUAL',param:[7104102,3]}],
                 finishCondComb:'LOGIC_NONE',failCond:[],
                 finishCond:[{type:'QUEST_CONTENT_COMPLETE_TALK',param:[7104103,0],count:0}],
                 finishExec:[{type:'QUEST_EXEC_UNREGISTER_DYNAMIC_GROUP',param:['166001188','1']}]}
                """, QuestData.class);
        assertTrue(WorldQuestGroups.matches(data));
        data.getFinishCond().getFirst().getParam()[0]++;
        assertFalse(WorldQuestGroups.matches(data));
        data.getFinishCond().getFirst().getParam()[0]--;
        data.getFinishExec().getFirst().getParam()[1] = "0";
        assertFalse(WorldQuestGroups.matches(data));
    }
}
