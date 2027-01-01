package emu.grasscutter.server.packet.send;

import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.common.PointData;
import emu.grasscutter.net.proto.DungeonEntryInfoRspOuterClass.DungeonEntryInfoRsp;
import emu.grasscutter.utils.JsonUtils;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceLock;

@ExtendWith(ServerResourceFixture.class)
@ResourceLock("GameData")
final class PacketDungeonEntryInfoRspTest {
    @Test
    void excludesTestStateDungeonsFromTheEntranceList() throws Exception {
        var dungeons = emu.grasscutter.data.GameData.getDungeonDataMap();
        var oldRelease = dungeons.put(
                4010,
                JsonUtils.decode(
                        "{\"id\":4010,\"stateType\":\"DUNGEON_STATE_RELEASE\"}",
                        emu.grasscutter.data.excels.dungeon.DungeonData.class));
        var oldTest = dungeons.put(
                75,
                JsonUtils.decode(
                        "{\"id\":75,\"stateType\":\"DUNGEON_STATE_TEST\"}",
                        emu.grasscutter.data.excels.dungeon.DungeonData.class));
        try {
            PointData point =
                    JsonUtils.decode(
                            "{\"id\":991,\"$type\":\"DungeonEntry\",\"dungeonIds\":[4010,75]}",
                            PointData.class);
            var packet = new PacketDungeonEntryInfoRsp(point, List.of(1001));
            var response = DungeonEntryInfoRsp.parseFrom(packet.getData());

            assertEquals(1, response.getDungeonEntryPointListCount());
            var entries = response.getDungeonEntryPointList(0).getDungeonEntryListList();
            var ids = entries.stream().map(e -> e.getDungeonId()).toList();
            assertTrue(ids.contains(4010));
            assertTrue(ids.contains(1001));
            assertFalse(ids.contains(75));
        } finally {
            if (oldRelease == null) dungeons.remove(4010);
            else dungeons.put(4010, oldRelease);
            if (oldTest == null) dungeons.remove(75);
            else dungeons.put(75, oldTest);
        }
    }
}
