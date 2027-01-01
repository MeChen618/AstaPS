package emu.grasscutter.server.packet.send;

import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.quest.GameMainQuest;
import emu.grasscutter.game.quest.enums.ParentQuestState;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.FinishedParentQuestNotifyOuterClass.FinishedParentQuestNotify;
import emu.grasscutter.net.proto.FinishedParentQuestUpdateNotifyOuterClass.FinishedParentQuestUpdateNotify;
import emu.grasscutter.net.proto.ParentQuestOuterClass.ParentQuest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public class PacketFinishedParentQuestNotify extends BasePacket {

    public PacketFinishedParentQuestNotify(Player player) {
        this(collectParentQuests(player));
    }

    private PacketFinishedParentQuestNotify(Collection<ParentQuest> quests) {
        super(PacketOpcodes.FinishedParentQuestNotify, true);

        this.setData(FinishedParentQuestNotify.newBuilder().addAllParentQuestList(quests));
    }

    /**
     * Builds the initial {@code FinishedParentQuestNotify} plus any follow-up {@code
     * FinishedParentQuestUpdateNotify} chunks needed to stay below KCP's 255-fragment limit.
     */
    public static List<BasePacket> buildPackets(Player player) {
        return buildPackets(player, PacketPayloadChunker.MAX_PAYLOAD_BYTES);
    }

    static List<BasePacket> buildPackets(Player player, int maxPayloadBytes) {
        var chunks =
                PacketPayloadChunker.chunk(
                        collectParentQuests(player),
                        FinishedParentQuestNotify.PARENT_QUEST_LIST_FIELD_NUMBER,
                        FinishedParentQuestUpdateNotify.PARENT_QUEST_LIST_FIELD_NUMBER,
                        0,
                        maxPayloadBytes);
        var packets = new ArrayList<BasePacket>(chunks.size());
        packets.add(new PacketFinishedParentQuestNotify(chunks.get(0)));
        for (int i = 1; i < chunks.size(); i++) {
            packets.add(PacketFinishedParentQuestUpdateNotify.fromProtos(chunks.get(i)));
        }
        return packets;
    }

    private static List<ParentQuest> collectParentQuests(Player player) {
        var quests = new ArrayList<ParentQuest>();

        // Despite the name this sends unfinished parents too, each one flagged not-finished. With
        // questing off that is what makes an old account replay the opening Paimon talk: it still
        // has fifty-odd chapters saved in PARENT_QUEST_STATE_NONE, so the client is told the
        // prologue is live. A fresh account sends none of this, which is why only old ones broke.
        var questingEnabled = emu.grasscutter.game.quest.QuestManager.isQuestingActive();

        var forcedFinished = player.getForcedFinishedQuests();

        for (GameMainQuest mainQuest : player.getQuestManager().getMainQuests().values()) {
            // Canceled Quests do not appear in this packet
            if (mainQuest.getState() == ParentQuestState.PARENT_QUEST_STATE_CANCELED) continue;
            if (mainQuest.getState() != ParentQuestState.PARENT_QUEST_STATE_FINISHED
                    && forcedFinished != null
                    && forcedFinished.contains(mainQuest.getParentQuestId())) {
                continue;
            }
            if (!questingEnabled
                    && mainQuest.getState() != ParentQuestState.PARENT_QUEST_STATE_FINISHED
                    && !mainQuest.isAddedByCommand()) continue;
            quests.add(mainQuest.toProto(false));
        }

        return quests;
    }
}
