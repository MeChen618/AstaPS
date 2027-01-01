package emu.grasscutter.server.packet.send;

import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.QuestListNotifyOuterClass.QuestListNotify;
import emu.grasscutter.net.proto.QuestListUpdateNotifyOuterClass.QuestListUpdateNotify;
import emu.grasscutter.net.proto.QuestOuterClass.Quest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public class PacketQuestListNotify extends BasePacket {

    public PacketQuestListNotify(Player player) {
        this(collectQuests(player));
    }

    private PacketQuestListNotify(Collection<Quest> quests) {
        super(PacketOpcodes.QuestListNotify, true);

        this.setData(QuestListNotify.newBuilder().addAllQuestList(quests));
    }

    /**
     * Builds the initial {@code QuestListNotify} plus any follow-up {@code QuestListUpdateNotify}
     * chunks needed to stay below KCP's 255-fragment limit.
     */
    public static List<BasePacket> buildPackets(Player player) {
        return buildPackets(player, PacketPayloadChunker.MAX_PAYLOAD_BYTES);
    }

    static List<BasePacket> buildPackets(Player player, int maxPayloadBytes) {
        var chunks =
                PacketPayloadChunker.chunk(
                        collectQuests(player),
                        QuestListNotify.QUEST_LIST_FIELD_NUMBER,
                        QuestListUpdateNotify.QUEST_LIST_FIELD_NUMBER,
                        0,
                        maxPayloadBytes);
        var packets = new ArrayList<BasePacket>(chunks.size());
        packets.add(new PacketQuestListNotify(chunks.get(0)));
        for (int i = 1; i < chunks.size(); i++) {
            packets.add(PacketQuestListUpdateNotify.fromProtos(chunks.get(i)));
        }
        return packets;
    }

    private static List<Quest> collectQuests(Player player) {
        var quests = new ArrayList<Quest>();

        // With questing off, an account that played with it ON still has its old sub-quests saved,
        // and sending them back as unfinished is what makes the client replay the opening cutscene
        // - no cutscene setting reaches that, because the client decides it from quest state. New
        // accounts have nothing saved, which is why only old ones were affected.
        var questingEnabled = emu.grasscutter.game.quest.QuestManager.isQuestingActive();
        var forcedFinished = player.getForcedFinishedQuests();

        player.getQuestManager()
                .forEachQuest(quest -> {
                    var state = quest.getState();
                    if (state == QuestState.QUEST_STATE_UNSTARTED || quest.isRetiredWithParent())
                        return;
                    if (state != QuestState.QUEST_STATE_FINISHED
                            && forcedFinished != null
                            && forcedFinished.contains(quest.getMainQuestId())) {
                        return;
                    }
                    // Statue activation (main quest 303) must remain visible even with questing
                    // off.
                    if (!questingEnabled
                            && state != QuestState.QUEST_STATE_FINISHED
                            && quest.getMainQuestId() != 303
                            && !emu.grasscutter.game.quest.QuestManager.isQuestVisible(quest))
                        return;
                    quests.add(quest.toProto());
                });

        return quests;
    }
}
