package emu.grasscutter.game.avatar;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.common.FightPropData;
import emu.grasscutter.data.excels.ProudSkillData;
import emu.grasscutter.data.excels.avatar.AvatarData;
import emu.grasscutter.data.excels.avatar.AvatarSkillDepotData;
import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.player.PlayerProgressManager;
import emu.grasscutter.game.props.ElementType;
import emu.grasscutter.game.quest.GameMainQuest;
import emu.grasscutter.game.quest.GameQuest;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.utils.JsonUtils;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceLock;

@SuppressWarnings("deprecation")
@ExtendWith(ServerResourceFixture.class)
@ResourceLock("GameData")
class AvatarSpecialProudSkillTest {
    @Test
    void specialProudSkillUnlocksOnlyWhenItsQuestIsFinished() throws Exception {
        var player = new TestPlayer();
        if (player.getProgressManager() == null) {
            set(player, "progressManager", new PlayerProgressManager(player));
        }
        var questData = new QuestData();
        set(questData, "subId", 900001);
        set(questData, "mainId", 9000);
        set(questData, "finishCond", List.of());
        set(questData, "failCond", List.of());

        var proudSkills = GameData.getProudSkillDataMap();
        var quests = GameData.getQuestDataMap();
        var depots = GameData.getAvatarSkillDepotDataMap();
        var oldQuest = quests.put(900001, questData);
        var oldConditional = proudSkills.put(90001, proudSkill(90001, 900));
        var oldLegacy = proudSkills.put(90101, proudSkill(90101, 901));
        var oldUnsupported = proudSkills.put(90201, proudSkill(90201, 902));
        AvatarSkillDepotData oldDepot = null;
        try {
            var mainQuest = new GameMainQuest(player, 9000);
            var quest = new GameQuest(mainQuest, questData);
            mainQuest.getChildQuests().put(900001, quest);
            player.getQuestManager().getMainQuests().put(9000, mainQuest);

            var depot =
                    JsonUtils.decode(
                            JsonParser.parseString(
                                    """
                                    {
                                      "id": 90001,
                                      "skills": [],
                                      "talents": [],
                                      "inherentProudSkillOpens": [],
                                      "specialProudSkillOpens": [
                                        {
                                          "proudSkillGroupId": 900,
                                          "LOFMEPDPLBL": [900001],
                                          "unlockCondition": "SPECIAL_PROUD_SKILL_OPEN_CONDITION_TYPE_QUEST_FINISH"
                                        },
                                        { "proudSkillGroupId": 901 },
                                        {
                                          "proudSkillGroupId": 902,
                                          "unlockCondition": "UNSUPPORTED_CONDITION"
                                        }
                                      ]
                                    }
                                    """),
                            AvatarSkillDepotData.class);
            set(depot, "elementType", ElementType.None);
            oldDepot = depots.put(90001, depot);
            var avatarData =
                    JsonUtils.decode(
                            JsonParser.parseString(
                                    """
                                    {"id":10000002,"name":"Avatar_Test","hpBase":500,"hpGrowthCurve":[1,2],"fetters":[]}
                                    """),
                            AvatarData.class);
            set(avatarData, "skillDepot", depot);
            var avatar = new Avatar(avatarData);
            avatar.setOwner(player);

            quest.setState(QuestState.QUEST_STATE_UNFINISHED);
            avatar.setSkillDepotData(depot, false);
            assertFalse(avatar.getProudSkillList().contains(90001));
            assertTrue(avatar.getProudSkillList().contains(90101));
            assertFalse(avatar.getProudSkillList().contains(90201));

            player.getAvatars().getAvatars().put(avatar.getAvatarId(), avatar);
            quest.setState(QuestState.QUEST_STATE_FINISHED);
            player.loggedIn = true;
            player.getAvatars().refreshQuestProudSkills(900002);
            assertTrue(player.notifications.isEmpty());
            assertFalse(avatar.getProudSkillList().contains(90001));
            player.getAvatars().refreshQuestProudSkills(900001);
            assertTrue(avatar.getProudSkillList().contains(90001));

            player.getAvatars().refreshQuestProudSkills(900001);
            assertEquals(1, player.notifications.size());
            var change = emu.grasscutter.net.proto.ProudSkillChangeNotifyOuterClass
                    .ProudSkillChangeNotify.parseFrom(player.notifications.getFirst().getData());
            assertEquals(avatar.getGuid(), change.getAvatarGuid());
            assertEquals(avatar.getSkillDepotId(), change.getSkillDepotId());
            assertTrue(change.getProudSkillListList().contains(90001));
            assertEquals(0, change.getEntityId());

            player.loggedIn = false;
            // Inventory may compute stats before quest restoration has completed.
            quest.setState(QuestState.QUEST_STATE_UNFINISHED);
            avatar.recalcStats();
            assertFalse(avatar.getProudSkillList().contains(90001));
            quest.setState(QuestState.QUEST_STATE_FINISHED);
            player.getAvatars().refreshQuestProudSkills(0);
            assertEquals(1, player.notifications.size());
            assertTrue(avatar.getProudSkillList().contains(90001));
            assertTrue(avatar.getProudSkillList().contains(90101));
            assertFalse(avatar.getProudSkillList().contains(90201));
        } finally {
            restore(depots, 90001, oldDepot);
            restore(quests, 900001, oldQuest);
            restore(proudSkills, 90001, oldConditional);
            restore(proudSkills, 90101, oldLegacy);
            restore(proudSkills, 90201, oldUnsupported);
        }
    }

    private static ProudSkillData proudSkill(int id, int groupId) throws Exception {
        var data = new ProudSkillData();
        set(data, "proudSkillId", id);
        set(data, "proudSkillGroupId", groupId);
        set(data, "addProps", new FightPropData[0]);
        return data;
    }

    private static void set(Object target, String fieldName, Object value) throws Exception {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                var field = type.getDeclaredField(fieldName);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException e) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(fieldName);
    }

    private static <T> void restore(java.util.Map<Integer, T> map, int id, T old) {
        if (old == null) map.remove(id);
        else map.put(id, old);
    }

    private static final class TestPlayer extends Player {
        private boolean loggedIn;
        private final java.util.List<BasePacket> notifications = new java.util.ArrayList<>();

        @Override
        public boolean hasSentLoginPackets() {
            return loggedIn;
        }

        @Override
        public void sendPacket(BasePacket packet) {
            if (packet instanceof emu.grasscutter.server.packet.send.PacketProudSkillChangeNotify)
                notifications.add(packet);
        }
    }
}
