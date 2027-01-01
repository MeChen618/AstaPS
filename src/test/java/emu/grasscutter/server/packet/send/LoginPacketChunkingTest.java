package emu.grasscutter.server.packet.send;

import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.ItemData;
import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.quest.GameMainQuest;
import emu.grasscutter.game.quest.GameQuest;
import emu.grasscutter.game.quest.QuestManager;
import emu.grasscutter.game.quest.enums.ParentQuestState;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.FinishedParentQuestNotifyOuterClass.FinishedParentQuestNotify;
import emu.grasscutter.net.proto.FinishedParentQuestUpdateNotifyOuterClass.FinishedParentQuestUpdateNotify;
import emu.grasscutter.net.proto.ParentQuestOuterClass.ParentQuest;
import emu.grasscutter.net.proto.PlayerStoreNotifyOuterClass.PlayerStoreNotify;
import emu.grasscutter.net.proto.QuestListNotifyOuterClass.QuestListNotify;
import emu.grasscutter.net.proto.QuestListUpdateNotifyOuterClass.QuestListUpdateNotify;
import emu.grasscutter.net.proto.QuestOuterClass.Quest;
import emu.grasscutter.net.proto.StoreItemChangeNotifyOuterClass.StoreItemChangeNotify;
import emu.grasscutter.utils.JsonUtils;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import kcp.highway.ChannelConfig;
import kcp.highway.Kcp;
import org.junit.jupiter.api.Test;

final class LoginPacketChunkingTest {

    @Test
    void kcpConstantsMatchJavaKcpLimitAtMtu1400() {
        var channel = new ChannelConfig();
        channel.setMtu(1400);
        var writer = new Kcp(1L, null);
        try {
            writer.setAckMaskSize(channel.getAckMaskSize());
            writer.setMtu(channel.getMtu());
            assertEquals(32, writer.IKCP_OVERHEAD);
            assertEquals(
                    255 * (channel.getMtu() - writer.IKCP_OVERHEAD),
                    PacketPayloadChunker.MAX_KCP_PACKET_BYTES);
        } finally {
            writer.release();
        }
    }

    @Test
    void smallMessagesUseActualTagsAndLengthsAndKeepOneSnapshot() {
        var parents = new ArrayList<ParentQuest>();
        for (int i = 0; i < 40_000; ++i) {
            parents.add(ParentQuest.newBuilder().setParentQuestId(60_000 + i).build());
        }
        var size =
                FinishedParentQuestNotify.newBuilder()
                        .addAllParentQuestList(parents)
                        .build()
                        .getSerializedSize();
        assertEquals(240_000, size);
        assertEquals(1, splitParents(parents, size).size());
        var split = splitParents(parents, size - 1);
        assertEquals(2, split.size());
        assertEquals(parents, split.stream().flatMap(List::stream).toList());
    }

    @Test
    void defaultBudgetProducesCompleteMessagesAcceptedByTheWriter() {
        var entries = new ArrayList<ParentQuest>();
        for (int i = 0; i < 60_000; ++i) {
            entries.add(ParentQuest.newBuilder().setParentQuestId(60_000 + i).build());
        }
        var chunks = splitParents(entries, PacketPayloadChunker.MAX_PAYLOAD_BYTES);
        assertEquals(2, chunks.size());
        assertEquals(entries, chunks.stream().flatMap(List::stream).toList());

        var writer = new Kcp(1L, null);
        try {
            writer.setMtu(1400);
            for (var chunk : chunks) {
                var frame = new BasePacket(PacketOpcodes.FinishedParentQuestNotify, true);
                frame.buildHeader(Integer.MAX_VALUE);
                frame.setData(FinishedParentQuestNotify.newBuilder().addAllParentQuestList(chunk));
                var buffer = Unpooled.wrappedBuffer(frame.build());
                try {
                    int pending = writer.waitSnd();
                    assertEquals(0, writer.send(buffer));
                    assertTrue(writer.waitSnd() - pending <= 255);
                } finally {
                    buffer.release();
                }
            }
        } finally {
            writer.release();
        }
    }

    @Test
    void indivisibleOversizedEntryNeverProducesAPartialSnapshot() {
        var small = ParentQuest.newBuilder().setParentQuestId(101).build();
        var huge =
                ParentQuest.newBuilder()
                        .setParentQuestId(102)
                        .addAllQuestVar(Collections.nCopies(90_000, Integer.MAX_VALUE))
                        .build();
        assertTrue(huge.getSerializedSize() > PacketPayloadChunker.MAX_KCP_PACKET_BYTES);
        var entries = List.of(small, huge, small);
        assertEquals(List.of(entries), splitParents(entries, PacketPayloadChunker.MAX_PAYLOAD_BYTES));
    }

    private static List<List<ParentQuest>> splitParents(List<ParentQuest> entries, int budget) {
        return PacketPayloadChunker.chunk(
                entries,
                FinishedParentQuestNotify.PARENT_QUEST_LIST_FIELD_NUMBER,
                FinishedParentQuestUpdateNotify.PARENT_QUEST_LIST_FIELD_NUMBER,
                0,
                budget);
    }

    private static List<List<Quest>> splitQuests(List<Quest> entries, int budget) {
        return PacketPayloadChunker.chunk(
                entries,
                QuestListNotify.QUEST_LIST_FIELD_NUMBER,
                QuestListUpdateNotify.QUEST_LIST_FIELD_NUMBER,
                0,
                budget);
    }

    private static void checkPacketSizes(List<BasePacket> packets) {
        for (var packet : packets) {
            if (packet.shouldBuildHeader()) packet.buildHeader(Integer.MAX_VALUE);
            assertTrue(packet.build().length <= PacketPayloadChunker.MAX_KCP_PACKET_BYTES);
        }
    }

    @Test
    void chunkerPreservesEmptySingleAndMultiChunkBoundaries() {
        var empty = splitQuests(List.of(), 128);
        assertEquals(1, empty.size());
        assertTrue(empty.get(0).isEmpty());

        var entries = new ArrayList<Quest>();
        for (int i = 1; i <= 25; i++) {
            entries.add(
                    Quest.newBuilder()
                            .setQuestId(35000 + i)
                            .setParentQuestId(350)
                            .setState(QuestState.QUEST_STATE_FINISHED.getValue())
                            .build());
        }
        var chunks = splitQuests(entries, 100);
        assertTrue(chunks.size() > 1);
        var flattened = chunks.stream().flatMap(List::stream).toList();
        assertEquals(entries, flattened);

        // A single entry exceeding the budget is still emitted rather than dropped.
        var tinyBudget = splitQuests(List.of(entries.get(0)), 1);
        assertEquals(1, tinyBudget.size());
        assertEquals(List.of(entries.get(0)), tinyBudget.get(0));
    }

    @Test
    void playerStoreSyncSplitsOversizedInventoryIntoStoreAndChangePackets() throws Exception {
        var player = quietPlayer();
        var items = GameData.getItemDataMap();
        var saved = new ArrayList<ItemData>();
        var ids = new ArrayList<Integer>();
        try {
            for (int i = 0; i < 40; i++) {
                int id = 990_000 + i;
                ids.add(id);
                var data =
                        JsonUtils.decode(
                                """
                                {"id":%d,"itemType":"ITEM_MATERIAL","materialType":"MATERIAL_NONE","stackLimit":9999}
                                """
                                        .formatted(id),
                                ItemData.class);
                data.onLoad();
                saved.add(items.put(id, data));
                assertTrue(player.getInventory().addItem(id, i + 1));
            }

            var packets = PacketPlayerStoreNotify.buildPackets(player, 256);
            checkPacketSizes(packets);
            assertTrue(packets.size() > 1, "inventory should split under tight budget");
            assertEquals(PacketOpcodes.PlayerStoreNotify, packets.get(0).getOpcode());

            var before =
                    PlayerStoreNotify.parseFrom(new PacketPlayerStoreNotify(player).getData());
            var seen = new ArrayList<emu.grasscutter.net.proto.ItemOuterClass.Item>();
            var first = PlayerStoreNotify.parseFrom(packets.get(0).getData());
            assertEquals(before.getWeightLimit(), first.getWeightLimit());
            assertEquals(before.getStoreType(), first.getStoreType());
            seen.addAll(first.getItemListList());

            for (int i = 1; i < packets.size(); i++) {
                assertEquals(PacketOpcodes.StoreItemChangeNotify, packets.get(i).getOpcode());
                var chunk = StoreItemChangeNotify.parseFrom(packets.get(i).getData());
                assertEquals(first.getStoreType(), chunk.getStoreType());
                seen.addAll(chunk.getItemListList());
            }
            assertEquals(ids.size(), seen.size());
            assertEquals(before.getItemListList(), seen);
        } finally {
            for (int i = 0; i < ids.size(); i++) {
                if (saved.get(i) == null) items.remove(ids.get(i).intValue());
                else items.put(ids.get(i).intValue(), saved.get(i));
            }
        }
    }

    @Test
    void questAndParentQuestSyncSplitOversizedLogsAndKeepEmptyInitialNotify() throws Exception {
        var emptyPlayer = playerWithQuestManager();
        var emptyQuests = PacketQuestListNotify.buildPackets(emptyPlayer, 128);
        assertEquals(1, emptyQuests.size());
        assertEquals(PacketOpcodes.QuestListNotify, emptyQuests.get(0).getOpcode());
        assertEquals(0, QuestListNotify.parseFrom(emptyQuests.get(0).getData()).getQuestListCount());

        var emptyParents = PacketFinishedParentQuestNotify.buildPackets(emptyPlayer, 128);
        assertEquals(1, emptyParents.size());
        assertEquals(PacketOpcodes.FinishedParentQuestNotify, emptyParents.get(0).getOpcode());
        assertEquals(
                0,
                FinishedParentQuestNotify.parseFrom(emptyParents.get(0).getData())
                        .getParentQuestListCount());

        var player = playerWithQuestManager();
        var expectedSubIds = new HashSet<Integer>();
        var expectedParentIds = new HashSet<Integer>();
        var stateField = GameMainQuest.class.getDeclaredField("state");
        stateField.setAccessible(true);
        var finishedField = GameMainQuest.class.getDeclaredField("isFinished");
        finishedField.setAccessible(true);

        for (int p = 1; p <= 20; p++) {
            int parentId = 80_000 + p;
            expectedParentIds.add(parentId);
            var main = new GameMainQuest(player, parentId);
            stateField.set(main, ParentQuestState.PARENT_QUEST_STATE_FINISHED);
            finishedField.set(main, true);
            for (int s = 1; s <= 3; s++) {
                int subId = parentId * 10 + s;
                expectedSubIds.add(subId);
                var subData =
                        JsonUtils.decode(
                                """
                                {"subId":%d,"mainId":%d,"finishCond":[],"failCond":[]}
                                """
                                        .formatted(subId, parentId),
                                QuestData.class);
                var sub = new GameQuest(main, subData);
                sub.setState(QuestState.QUEST_STATE_FINISHED);
                main.getChildQuests().put(subId, sub);
            }
            player.getQuestManager().getMainQuests().put(parentId, main);
        }

        var questPackets = PacketQuestListNotify.buildPackets(player, 256);
        checkPacketSizes(questPackets);
        assertTrue(questPackets.size() > 1, "sub-quests should split under tight budget");
        assertEquals(PacketOpcodes.QuestListNotify, questPackets.get(0).getOpcode());
        var seenSubIds = new HashSet<Integer>();
        QuestListNotify.parseFrom(questPackets.get(0).getData())
                .getQuestListList()
                .forEach(q -> seenSubIds.add(q.getQuestId()));
        for (int i = 1; i < questPackets.size(); i++) {
            assertEquals(PacketOpcodes.QuestListUpdateNotify, questPackets.get(i).getOpcode());
            QuestListUpdateNotify.parseFrom(questPackets.get(i).getData())
                    .getQuestListList()
                    .forEach(q -> seenSubIds.add(q.getQuestId()));
        }
        assertEquals(expectedSubIds, seenSubIds);

        var parentPackets = PacketFinishedParentQuestNotify.buildPackets(player, 256);
        checkPacketSizes(parentPackets);
        assertTrue(parentPackets.size() > 1, "parent quests should split under tight budget");
        assertEquals(PacketOpcodes.FinishedParentQuestNotify, parentPackets.get(0).getOpcode());
        var seenParentIds = new HashSet<Integer>();
        FinishedParentQuestNotify.parseFrom(parentPackets.get(0).getData())
                .getParentQuestListList()
                .forEach(q -> seenParentIds.add(q.getParentQuestId()));
        for (int i = 1; i < parentPackets.size(); i++) {
            assertEquals(
                    PacketOpcodes.FinishedParentQuestUpdateNotify,
                    parentPackets.get(i).getOpcode());
            FinishedParentQuestUpdateNotify.parseFrom(parentPackets.get(i).getData())
                    .getParentQuestListList()
                    .forEach(q -> seenParentIds.add(q.getParentQuestId()));
        }
        assertEquals(expectedParentIds, seenParentIds);
    }

    private static Player playerWithQuestManager() throws Exception {
        var player = quietPlayer();
        var questManager = new QuestManager(player);
        var qmField = Player.class.getDeclaredField("questManager");
        qmField.setAccessible(true);
        qmField.set(player, questManager);
        return player;
    }

    private static Player quietPlayer() {
        return new Player() {
            @Override
            public void save() {}

            @Override
            public void sendPacket(BasePacket packet) {}
        };
    }
}
