package emu.grasscutter.game.systems;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.avatar.AvatarSkillDepotData;
import emu.grasscutter.data.excels.reliquary.ReliquarySetData;
import emu.grasscutter.game.avatar.Avatar;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.DeleteReliquaryWearCustomDataReqOuterClass.DeleteReliquaryWearCustomDataReq;
import emu.grasscutter.net.proto.GetReliquaryWearCustomDataReqOuterClass.GetReliquaryWearCustomDataReq;
import emu.grasscutter.net.proto.GetReliquaryWearCustomDataRspOuterClass.GetReliquaryWearCustomDataRsp;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

@ExtendWith(ServerResourceFixture.class)
final class ReliquaryWearPresetsTest {
    private static final int ID = 10000089;
    private static final int ELEMENT = 2;
    private final Gson gson = new Gson();
    private final Map<Integer, ReliquarySetData> previous = new HashMap<>();
    private Field instance;
    private Object oldConfig;
    private int saves;
    private BasePacket last;
    private Player player;
    private ReliquarySystem system;
    @TempDir Path dir;

    @BeforeEach
    void setup() throws Exception {
        var cfg = new ReliquaryConfig();
        cfg.mainProps.put(3, Set.of(3));
        cfg.mainProps.put(4, Set.of(42));
        cfg.mainProps.put(5, Set.of(20, 22));
        cfg.appendProps.add(23);
        instance = ReliquaryConfig.class.getDeclaredField("instance");
        instance.setAccessible(true);
        oldConfig = instance.get(null);
        instance.set(null, cfg);
        for (int id : List.of(15031, 15032)) {
            previous.put(id, GameData.getReliquarySetDataMap()
                    .put(id, gson.fromJson("{setId:" + id + "}", ReliquarySetData.class)));
        }
        player = new Player() {
            @Override public void save() { saves++; }
            @Override public void sendPacket(BasePacket packet) { last = packet; }
        };
        var depot = gson.fromJson("{elementType:'Water'}", AvatarSkillDepotData.class);
        player.getAvatars().getAvatars().put(ID, new Avatar() {
            @Override public int getAvatarId() { return ID; }
            @Override public AvatarSkillDepotData getSkillDepot() { return depot; }
        });
        system = new ReliquarySystem(player, 0);
    }

    @AfterEach
    void restore() throws Exception {
        instance.set(null, oldConfig);
        previous.forEach((id, data) -> {
            if (data == null) GameData.getReliquarySetDataMap().remove(id.intValue());
            else GameData.getReliquarySetDataMap().put(id.intValue(), data);
        });
    }

    private GetReliquaryWearCustomDataRsp read() throws Exception {
        system.handle(PacketOpcodes.GetReliquaryWearCustomDataReq,
                GetReliquaryWearCustomDataReq.newBuilder().setAvatarId(ID)
                        .setAvatarElementType(ELEMENT).build().toByteArray());
        assertEquals(PacketOpcodes.GetReliquaryWearCustomDataRsp, last.getOpcode());
        return GetReliquaryWearCustomDataRsp.parseFrom(last.getData());
    }

    @Test
    void readsAndDeletesNeverSeedSlotsAndRepeatedImportsNeverReplaceThem() throws Exception {
        assertEquals(0, read().getCustomDataListCount());
        assertEquals(0, system.importWearPresets(ID + 1, dir.resolve("unused.json")));
        assertEquals(0, saves);
        assertEquals(2, system.importWearPresets(ID, dir.resolve("unused.json")));
        assertEquals(1, saves);
        assertEquals(2, read().getCustomDataListCount());
        assertEquals(0, system.importWearPresets(ID, dir.resolve("unused.json")));
        assertEquals(1, saves);
        var remove = DeleteReliquaryWearCustomDataReq.newBuilder()
                .setAvatarId(ID).setAvatarElementType(ELEMENT).setIndex(0).build();
        system.handle(PacketOpcodes.DeleteReliquaryWearCustomDataReq, remove.toByteArray());
        assertEquals(1, read().getCustomDataListCount());
        assertEquals(15031, read().getCustomDataList(0).getReliquarySetIdList(0));
        assertEquals(0, system.importWearPresets(ID, dir.resolve("unused.json")));
        system.handle(PacketOpcodes.DeleteReliquaryWearCustomDataReq, remove.toByteArray());
        assertEquals(0, read().getCustomDataListCount());
        assertEquals(3, saves);
    }

    @Test
    void customSecondSlotIsPreserved() throws Exception {
        var state = player.getReliquaryState();
        var saved = new ReliquaryState.Wear();
        saved.avatarId = ID;
        saved.element = ELEMENT;
        saved.index = 1;
        state.wear.put(ReliquaryState.wearKey(ID, ELEMENT, 1), saved);
        assertEquals(0, system.importWearPresets(ID, dir.resolve("unused.json")));
        assertEquals(1, read().getCustomDataListCount());
        assertEquals(saved.proto(), read().getCustomDataList(0));
        assertEquals(0, saves);
    }

    @Test
    void invalidOverridesRejectTheEntirePairWithoutBreakingOtherSettings() throws Exception {
        var file = dir.resolve("override.json");
        var pair = ReliquaryWearPresets.load(file, ID, ELEMENT);
        assertEquals(2, pair.size());
        var valid = gson.toJson(Map.of(ID + ":" + ELEMENT, pair));
        Files.writeString(file, valid);
        assertEquals(2, ReliquaryWearPresets.load(file, ID, ELEMENT).size());
        var state = player.getReliquaryState();
        state.enabledOptions.add(7);
        for (var bad : List.of("{", "null", "[]", valid.replace("15031", "0"),
                valid.replace("[15031]", "[]"),
                valid.replace("\"4\":42,", ""),
                valid.replace("\"index\":1", "\"index\":0"),
                valid.replace("\"index\":0,", ""),
                valid.replace("\"element\":2", "\"element\":1"),
                valid.replace("\"append\":[23]", "\"append\":null"),
                valid.replace("\"4\":42", "\"4\":20"))) {
            assertNotEquals(valid, bad);
            Files.writeString(file, bad);
            assertTrue(ReliquaryWearPresets.load(file, ID, ELEMENT).isEmpty(), bad);
            assertEquals(0, system.importWearPresets(ID, file));
            assertEquals(0, read().getCustomDataListCount());
            assertEquals(Set.of(7), state.enabledOptions);
        }
        assertEquals(0, saves);
    }
}
