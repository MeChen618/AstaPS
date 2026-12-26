package emu.grasscutter.game.quest;

import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.data.excels.world.LevelTagData;
import emu.grasscutter.data.excels.world.LevelTagGroupData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.player.TeamManager;
import emu.grasscutter.game.quest.content.ContentCurrentState;
import emu.grasscutter.game.quest.enums.QuestContent;
import emu.grasscutter.game.quest.enums.QuestExec;
import emu.grasscutter.game.quest.exec.ExecChangeSceneLevelTag;
import emu.grasscutter.game.quest.exec.ExecGrantTrialAvatarAndLockTeam;
import emu.grasscutter.game.quest.exec.ExecLockAvatarTeam;
import emu.grasscutter.game.quest.exec.ExecLockMirrorAvatarTeam;
import emu.grasscutter.game.quest.exec.ExecUnlockAvatarTeam;
import emu.grasscutter.game.quest.exec.ExecUnlockMirrorAvatarTeam;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.utils.JsonUtils;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Regression tests for quest team lock/unlock/mirror execs and scene level tag exec/content (#253).
 */
final class QuestTeamAndLevelTagTest {
    private static final int TAG_INITIAL = 999001;
    private static final int TAG_SWITCHED = 999002;
    private static final int TAG_OTHER_GROUP = 999010;
    private static final int GROUP_MAIN = 9991;
    private static final int GROUP_OTHER = 9992;

    @AfterEach
    void cleanup() {
        GameData.getLevelTagDataMap().remove(TAG_INITIAL);
        GameData.getLevelTagDataMap().remove(TAG_SWITCHED);
        GameData.getLevelTagDataMap().remove(TAG_OTHER_GROUP);
        GameData.getLevelTagGroupDataMap().remove(GROUP_MAIN);
        GameData.getLevelTagGroupDataMap().remove(GROUP_OTHER);
    }

    @Test
    @DisplayName("Level tag transitions update active tags, scene tags, and SCENE_LEVEL_TAG_EQ")
    void levelTagTransitionsUpdateActiveStateAndSceneTags() {
        registerLevelTag(
                TAG_INITIAL,
                """
                {"ID":999001,"sceneId":5,"addSceneTagIdList":[1201],"removeSceneTagIdList":[1202]}
                """);
        registerLevelTag(
                TAG_SWITCHED,
                """
                {"ID":999002,"sceneId":5,"addSceneTagIdList":[1202,1203],"removeSceneTagIdList":[1201]}
                """);
        registerLevelTag(
                TAG_OTHER_GROUP,
                """
                {"ID":999010,"sceneId":3,"addSceneTagIdList":[2001],"removeSceneTagIdList":[]}
                """);
        registerLevelTagGroup(
                GROUP_MAIN,
                """
                {"ID":9991,"levelTagGroupList":[{"levelTagIdList":[999001,999002]}],"DDHPDJNLNJC":[999001]}
                """);
        registerLevelTagGroup(
                GROUP_OTHER,
                """
                {"ID":9992,"levelTagGroupList":[{"levelTagIdList":[999010]}],"DDHPDJNLNJC":[]}
                """);

        var player = quietPlayer();
        player.getSceneTags().computeIfAbsent(5, k -> new java.util.HashSet<>()).add(1201);
        var quest = stubQuest(player, 40065, 4006509);
        var exec = new ExecChangeSceneLevelTag();
        var content = new ContentCurrentState();

        // Default initial tag is active before any switch.
        assertTrue(ContentCurrentState.checkOnStart(QuestContent.QUEST_CONTENT_SCENE_LEVEL_TAG_EQ));
        assertTrue(content.execute(quest, levelTagCond(TAG_INITIAL), ""));
        assertFalse(content.execute(quest, levelTagCond(TAG_SWITCHED), ""));
        assertFalse(content.execute(quest, levelTagCond(0), ""));

        // Switching to TAG_SWITCHED deactivates TAG_INITIAL and swaps scene tags.
        assertTrue(exec.execute(quest, null, String.valueOf(TAG_SWITCHED)));
        assertFalse(content.execute(quest, levelTagCond(TAG_INITIAL), ""));
        assertTrue(content.execute(quest, levelTagCond(TAG_SWITCHED), "", TAG_SWITCHED));
        assertFalse(content.execute(quest, levelTagCond(TAG_SWITCHED), "", TAG_INITIAL));
        assertFalse(player.getProgressManager().checkSceneTag(5, 1201));
        assertTrue(player.getProgressManager().checkSceneTag(5, 1202));
        assertTrue(player.getProgressManager().checkSceneTag(5, 1203));

        // Independent group stays active alongside GROUP_MAIN.
        assertTrue(exec.execute(quest, null, String.valueOf(TAG_OTHER_GROUP)));
        assertEquals(
                Set.of(TAG_SWITCHED, TAG_OTHER_GROUP),
                player.getPlayerProgress().getActiveLevelTagIds());
        assertTrue(content.execute(quest, levelTagCond(TAG_SWITCHED), ""));
        assertTrue(content.execute(quest, levelTagCond(TAG_OTHER_GROUP), ""));
        assertTrue(player.getProgressManager().checkSceneTag(3, 2001));

        // Invalid or unknown level tags fail cleanly without mutating state.
        assertFalse(exec.execute(quest, null, "0"));
        assertFalse(exec.execute(quest, null, "bad"));
        assertFalse(exec.execute(quest, null, "9999999"));
        assertEquals(
                Set.of(TAG_SWITCHED, TAG_OTHER_GROUP),
                player.getPlayerProgress().getActiveLevelTagIds());
    }

    @Test
    @DisplayName("Quest team lock/unlock handlers guard team switching and release cleanly")
    void teamLockAndUnlockHandlersGuardAndReleaseTeamOperations() throws Exception {
        var sent = new ArrayList<BasePacket>();
        var player =
                new Player() {
                    @Override
                    public void save() {}

                    @Override
                    public void sendPacket(BasePacket packet) {
                        sent.add(packet);
                    }
                };
        var team = new TeamManager(player);
        team.getTeams().get(1).getAvatars().add(10000005);
        team.getTeams().get(2).getAvatars().add(10000021);
        setField(player, "teamManager", team);

        var quest = stubQuest(player, 40124, 4012407);
        var lock = new ExecLockAvatarTeam();
        var unlock = new ExecUnlockAvatarTeam();

        // Lock via V2 with mode + avatar IDs.
        var lockV2Param =
                JsonUtils.decode(
                        "{\"type\":\"QUEST_EXEC_LOCK_AVATAR_TEAM_V2\",\"param\":[\"1\",\"10000025\",\"10000080\"]}",
                        QuestData.QuestExecParam.class);
        assertTrue(lock.execute(quest, lockV2Param, "1", "10000025", "10000080"));
        assertTrue(team.isTeamLockedByQuest());
        assertEquals(40124, team.getQuestTeamLockParentQuestId());
        assertEquals(List.of(10000025, 10000080), team.getQuestLockedAvatarIds());

        // Switching teams while locked is blocked and replies with ChooseCurAvatarTeamRsp so UI does not stall.
        team.setCurrentTeam(2);
        assertEquals(1, team.getCurrentTeamId());
        assertTrue(
                sent.stream()
                        .anyMatch(p -> p.getOpcode() == PacketOpcodes.ChooseCurAvatarTeamRsp));

        // Unlocking via V2 restores normal team operations.
        var unlockV2Param =
                JsonUtils.decode(
                        "{\"type\":\"QUEST_EXEC_UNLOCK_AVATAR_TEAM_V2\",\"param\":[]}",
                        QuestData.QuestExecParam.class);
        assertTrue(unlock.execute(quest, unlockV2Param));
        assertFalse(team.isTeamLockedByQuest());
        assertTrue(team.getQuestLockedAvatarIds().isEmpty());
    }

    @Test
    @DisplayName("Mirror and trial-lock handlers parse gender branches and batch params cleanly")
    void mirrorAndGrantTrialLockHandlersParseAndToggleState() throws Exception {
        var player = quietPlayer();
        player.setMainCharacterId(10000007); // Lumine -> branch 1
        var team = new TeamManager(player);
        setField(player, "teamManager", team);

        var quest = stubQuest(player, 15036, 1503607);
        var lockMirror = new ExecLockMirrorAvatarTeam();
        var unlockMirror = new ExecUnlockMirrorAvatarTeam();
        var grantLock = new ExecGrantTrialAvatarAndLockTeam();

        assertTrue(lockMirror.execute(quest, null, "10035,10031;10035,10032", "1", "3"));
        assertTrue(team.isTeamLockedByQuest());
        assertTrue(team.isMirrorAvatarTeamActive());

        // An unlock triggered by a different parent quest must not release quest 15036's lock.
        var otherQuest = stubQuest(player, 99999, 9999901);
        assertTrue(unlockMirror.execute(otherQuest, null));
        assertTrue(new ExecUnlockAvatarTeam().execute(otherQuest, null));
        assertTrue(team.isTeamLockedByQuest());
        assertTrue(team.isMirrorAvatarTeamActive());

        // Unlocking from the owning quest clears both lock and mirror state.
        assertTrue(unlockMirror.execute(quest, null));
        assertFalse(team.isTeamLockedByQuest());
        assertFalse(team.isMirrorAvatarTeamActive());

        // Pre-login replay with a registered trial avatar must defer instead of locking without the trial character.
        int testTrialId = 99932;
        var prevTrial =
                GameData.getTrialAvatarDataMap()
                        .put(
                                testTrialId,
                                JsonUtils.decode(
                                        "{\"trialAvatarId\":99932,\"trialAvatarParamList\":[10000057,35]}",
                                        emu.grasscutter.data.excels.trial.TrialAvatarData.class));
        try {
            assertFalse(lockMirror.execute(quest, null, String.valueOf(testTrialId), "1", "3"));
            assertFalse(team.isTeamLockedByQuest());
            assertFalse(grantLock.execute(quest, null, String.valueOf(testTrialId)));
            assertFalse(team.isTeamLockedByQuest());
        } finally {
            if (prevTrial == null) GameData.getTrialAvatarDataMap().remove(testTrialId);
            else GameData.getTrialAvatarDataMap().put(testTrialId, prevTrial);
        }

        var batchV2Param =
                JsonUtils.decode(
                        "{\"type\":\"QUEST_EXEC_GRANT_TRIAL_AVATAR_BATCH_AND_LOCK_TEAM_V2\",\"param\":[\"1\",\"69,70\",\"0\"]}",
                        QuestData.QuestExecParam.class);
        assertTrue(grantLock.execute(quest, batchV2Param, "1", "69,70", "0"));
        assertTrue(team.isTeamLockedByQuest());

        // Parent-quest scoped unlock clears only matching quest lock.
        team.unlockAvatarTeamForQuest(99999);
        assertTrue(team.isTeamLockedByQuest());
        team.unlockAvatarTeamForQuest(15036);
        assertFalse(team.isTeamLockedByQuest());
    }

    @Test
    @DisplayName("Name-loaded QuestExec enum entries deserialize cleanly from QuestData JSON")
    void newQuestExecEnumNamesDeserializeFromJson() {
        for (String name :
                List.of(
                        "QUEST_EXEC_LOCK_AVATAR_TEAM",
                        "QUEST_EXEC_UNLOCK_AVATAR_TEAM",
                        "QUEST_EXEC_UNLOCK_AVATAR_TEAM_V2",
                        "QUEST_EXEC_LOCK_AVATAR_TEAM_V2",
                        "QUEST_EXEC_LOCK_MIRROR_AVATAR_TEAM",
                        "QUEST_EXEC_UNLOCK_MIRROR_AVATAR_TEAM",
                        "QUEST_EXEC_LOCK_DUNGEON_MIRROR_AVATAR_TEAM",
                        "QUEST_EXEC_UNLOCK_DUNGEON_MIRROR_AVATAR_TEAM",
                        "QUEST_EXEC_GRANT_TRIAL_AVATAR_AND_LOCK_TEAM",
                        "QUEST_EXEC_GRANT_TRIAL_AVATAR_AND_LOCK_TEAM_V2",
                        "QUEST_EXEC_GRANT_TRIAL_AVATAR_BATCH_AND_LOCK_TEAM_V2",
                        "QUEST_EXEC_CHANGE_SCENE_LEVEL_TAG")) {
            var parsed =
                    JsonUtils.decode(
                            "{\"type\":\"" + name + "\",\"param\":[]}",
                            QuestData.QuestExecParam.class);
            assertNotNull(parsed.getType(), name + " should deserialize");
            assertEquals(name, parsed.getType().name());
            assertNotEquals(0, parsed.getType().getValue());
        }
        assertSame(
                GameData.getLevelTagDataMap(), GameData.getMapByResourceDef(LevelTagData.class));
        assertSame(
                GameData.getLevelTagGroupDataMap(),
                GameData.getMapByResourceDef(LevelTagGroupData.class));
    }

    private static void registerLevelTag(int id, String json) {
        GameData.getLevelTagDataMap().put(id, JsonUtils.decode(json, LevelTagData.class));
    }

    private static void registerLevelTagGroup(int id, String json) {
        GameData.getLevelTagGroupDataMap().put(id, JsonUtils.decode(json, LevelTagGroupData.class));
    }

    private static QuestData.QuestContentCondition levelTagCond(int tagId) {
        return JsonUtils.decode(
                "{\"type\":\"QUEST_CONTENT_SCENE_LEVEL_TAG_EQ\",\"param\":[" + tagId + ",0]}",
                QuestData.QuestContentCondition.class);
    }

    private static Player quietPlayer() {
        return new Player() {
            @Override
            public void save() {}

            @Override
            public void sendPacket(BasePacket packet) {}
        };
    }

    private static GameQuest stubQuest(Player player, int mainId, int subId) {
        return new GameQuest() {
            @Override
            public Player getOwner() {
                return player;
            }

            @Override
            public int getMainQuestId() {
                return mainId;
            }

            @Override
            public int getSubQuestId() {
                return subId;
            }
        };
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = Player.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }
}
