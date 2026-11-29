package emu.grasscutter.game.entity;

import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.FeatureTagGroupData;
import emu.grasscutter.data.excels.avatar.VehicleData;
import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.avatar.Avatar;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.player.TeamManager;
import emu.grasscutter.game.props.*;
import emu.grasscutter.game.quest.QuestEventRecorder;
import emu.grasscutter.game.quest.QuestManager;
import emu.grasscutter.game.quest.QuestSystem;
import emu.grasscutter.game.quest.enums.QuestContent;
import emu.grasscutter.game.world.*;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.net.proto.VehicleInteractReqOuterClass.VehicleInteractReq;
import emu.grasscutter.net.proto.VehicleInteractRspOuterClass.VehicleInteractRsp;
import emu.grasscutter.net.proto.VehicleInteractTypeOuterClass.VehicleInteractType;
import emu.grasscutter.net.proto.VehicleMemberOuterClass.VehicleMember;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.recv.HandlerVehicleInteractReq;
import emu.grasscutter.server.packet.send.PacketVehicleInteractRsp;
import emu.grasscutter.utils.JsonUtils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.*;

@ExtendWith(ServerResourceFixture.class)
final class VehicleQuestEventsTest {
    @Test
    void packetRetriesCannotDuplicateMembershipOrQuestEvents() {
        var owner = new TestPlayer(42);
        var scene = new TestWorld.TestScene(TestWorld.create(owner), 3, SceneType.SCENE_WORLD);
        var vehicle = new EntityVehicle(scene, owner, 45001001, 0, new Position(), new Position());
        var original = member(42, 7);
        var changedAvatar = member(42, 99);
        vehicle.setFightProperty(FightProperty.FIGHT_PROP_CUR_HP, 123);
        new PacketVehicleInteractRsp(
                vehicle, original, VehicleInteractType.VehicleInteractType_VEHICLE_INTERACT_IN);
        new PacketVehicleInteractRsp(
                vehicle, original, VehicleInteractType.VehicleInteractType_VEHICLE_INTERACT_IN);
        assertEquals(1, vehicle.getVehicleMembers().size());
        assertEquals(List.of(QuestContent.QUEST_CONTENT_ENTER_VEHICLE), owner.quests.types());
        new PacketVehicleInteractRsp(
                vehicle,
                changedAvatar,
                VehicleInteractType.VehicleInteractType_VEHICLE_INTERACT_OUT);
        new PacketVehicleInteractRsp(
                vehicle,
                changedAvatar,
                VehicleInteractType.VehicleInteractType_VEHICLE_INTERACT_OUT);
        assertTrue(vehicle.getVehicleMembers().isEmpty());
        assertEquals(
                List.of(
                        QuestContent.QUEST_CONTENT_ENTER_VEHICLE,
                        QuestContent.QUEST_CONTENT_LEAVE_VEHICLE),
                owner.quests.types());
        assertEquals(123, vehicle.getFightProperty(FightProperty.FIGHT_PROP_CUR_HP));
        assertEquals(List.of(45001001, 45001001), owner.quests.firstParams());
    }

    @Test
    void aGuestLeavingTriggersTheGuestsQuestRatherThanTheOwners() {
        var owner = new TestPlayer(42);
        var guest = new TestPlayer(43);
        var scene = new TestWorld.TestScene(TestWorld.create(owner), 3, SceneType.SCENE_WORLD);
        scene.getPlayers().add(guest);
        var vehicle = new EntityVehicle(scene, owner, 45001001, 0, new Position(), new Position());
        assertTrue(vehicle.updateMember(member(43, 9), true));
        assertTrue(vehicle.updateMember(member(43, 10), false));
        assertTrue(owner.quests.types().isEmpty());
        assertEquals(
                List.of(
                        QuestContent.QUEST_CONTENT_ENTER_VEHICLE,
                        QuestContent.QUEST_CONTENT_LEAVE_VEHICLE),
                guest.quests.types());
        assertFalse(vehicle.updateMember(member(99, 9), false));
    }

    @Test
    void nativeQucusaurTagReportsBoardingAndDismountingThroughQuestEvents() {
        var nativeVehicle = JsonUtils.decode(
                "{ID:45003041,featureTagGroupID:30000014}", VehicleData.class);
        var nativeGroup = JsonUtils.decode(
                "{groupID:30000014,tagIDs:[30010,30014,30102,30103,0]}", FeatureTagGroupData.class);
        var vehicles = GameData.getVehicleDataMap();
        var tags = GameData.getFeatureTagGroupDataMap();
        assertSame(tags, GameData.getMapByResourceDef(FeatureTagGroupData.class));
        var originalVehicle = vehicles.put(nativeVehicle.getId(), nativeVehicle);
        var originalGroup = tags.put(nativeGroup.getId(), nativeGroup);
        try {
            var owner = new TestPlayer(42);
            var scene = new TestWorld.TestScene(TestWorld.create(owner), 3, SceneType.SCENE_WORLD);
            var vehicle = new EntityVehicle(scene, owner, 45003041, 0, new Position(), new Position());
            assertTrue(vehicle.updateMember(member(42, 7), true));
            assertFalse(vehicle.updateMember(member(42, 7), true));
            assertTrue(vehicle.updateMember(member(42, 7), false));
            assertEquals(
                    List.of(
                            QuestContent.QUEST_CONTENT_ENTER_VEHICLE,
                            QuestContent.QUEST_CONTENT_ENTER_FEATURE_TAG_VEHICLE,
                            QuestContent.QUEST_CONTENT_LEAVE_VEHICLE,
                            QuestContent.QUEST_CONTENT_LEAVE_FEATURE_TAG_VEHICLE),
                    owner.quests.types());
            assertEquals(List.of(45003041, 30010, 45003041, 30010), owner.quests.firstParams());

            var condition = new QuestData.QuestContentCondition();
            condition.setType(QuestContent.QUEST_CONTENT_ENTER_FEATURE_TAG_VEHICLE);
            condition.setParam(new int[] {30014, 0}); // Native objective 1501915.
            var handlers = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<
                    emu.grasscutter.game.quest.content.BaseContent>();
            new QuestSystem(null).registerHandler(
                    handlers, emu.grasscutter.game.quest.content.ContentEnterVehicle.class);
            var handler = handlers.get(condition.getType().getValue());
            assertTrue(handler.execute(null, condition, "", nativeGroup.getTagIds()));
            assertFalse(handler.execute(null, condition, "", 45003041));
        } finally {
            if (originalVehicle == null) vehicles.remove(nativeVehicle.getId());
            else vehicles.put(nativeVehicle.getId(), originalVehicle);
            if (originalGroup == null) tags.remove(nativeGroup.getId());
            else tags.put(nativeGroup.getId(), originalGroup);
        }
    }

    private static VehicleMember member(int uid, long guid) {
        return VehicleMember.newBuilder().setUid(uid).setAvatarGuid(guid).build();
    }

    @Test
    void invalidOrRepeatedVehiclePacketsDoNotRefillOrClearTheCurrentMount() throws Exception {
        var owner = new TestPlayer(42);
        var scene = new TestWorld.TestScene(TestWorld.create(owner), 3, SceneType.SCENE_WORLD);
        owner.setScene(scene);
        owner.getTeamManager().getActiveTeam().add(new EntityAvatar(scene, new Avatar()));
        var session = new RecordingSession(owner);
        owner.setSession(session);
        var first = makeBoat(scene, owner);
        var second = makeBoat(scene, owner);
        var board = VehicleInteractType.VehicleInteractType_VEHICLE_INTERACT_IN;
        var exit = VehicleInteractType.VehicleInteractType_VEHICLE_INTERACT_OUT;

        assertEquals(Retcode.RET_GADGET_NOT_VEHICLE_VALUE, interact(session, 12345, board).getRetcode());
        assertEquals(-1, owner.getStaminaManager().getVehicleId());
        assertEquals(0, interact(session, first.getId(), board).getRetcode());
        long staminaPackets = session.packets.stream()
                .filter(packet -> packet.getOpcode() == PacketOpcodes.VehicleStaminaNotify).count();
        assertEquals(0, interact(session, first.getId(), board).getRetcode());
        assertEquals(staminaPackets, session.packets.stream()
                .filter(packet -> packet.getOpcode() == PacketOpcodes.VehicleStaminaNotify).count());

        assertEquals(0, interact(session, second.getId(), board).getRetcode());
        assertEquals(0, interact(session, first.getId(), exit).getRetcode());
        assertEquals(second.getId(), owner.getStaminaManager().getVehicleId());
    }

    @Test
    void destroyingAnOrdinaryBoatClearsItsRiderAndVehicleStaminaTracking() throws Exception {
        var owner = new TestPlayer(42);
        var scene = new TestWorld.TestScene(TestWorld.create(owner), 3, SceneType.SCENE_WORLD);
        owner.setScene(scene);
        owner.getTeamManager().getActiveTeam().add(new EntityAvatar(scene, new Avatar()));
        var session = new RecordingSession(owner);
        owner.setSession(session);
        var boat = makeBoat(scene, owner);
        interact(session, boat.getId(), VehicleInteractType.VehicleInteractType_VEHICLE_INTERACT_IN);
        scene.getPlayers().add(owner);
        assertEquals(boat.getId(), owner.getStaminaManager().getVehicleId());

        boat.onDeath(0);
        assertEquals(-1, owner.getStaminaManager().getVehicleId());
        assertTrue(boat.getVehicleMembers().isEmpty());
        assertEquals(List.of(QuestContent.QUEST_CONTENT_ENTER_VEHICLE,
                QuestContent.QUEST_CONTENT_DESTROY_GADGET,
                QuestContent.QUEST_CONTENT_LEAVE_VEHICLE), owner.quests.types());
    }

    private static EntityVehicle makeBoat(Scene scene, TestPlayer owner) {
        var boat = new EntityVehicle(scene, owner, 45001001, 0, new Position(), new Position());
        scene.getEntities().put(boat.getId(), boat);
        return boat;
    }

    private static VehicleInteractRsp interact(RecordingSession session, int entityId,
                                                VehicleInteractType type) throws Exception {
        var request = VehicleInteractReq.newBuilder().setEntityId(entityId).setInteractType(type).build();
        new HandlerVehicleInteractReq().handle(session, new byte[0], request.toByteArray());
        return VehicleInteractRsp.parseFrom(session.packets.getLast().getData());
    }

    private static final class RecordingSession extends GameSession {
        final Player player;
        final List<BasePacket> packets = new ArrayList<>();
        RecordingSession(Player player) { super(null); this.player = player; }
        @Override public Player getPlayer() { return player; }
        @Override public void send(BasePacket packet) { packets.add(packet); }
    }

    private static final class TestPlayer extends Player {
        final QuestEventRecorder quests = new QuestEventRecorder(this);
        private final TeamManager team = new TeamManager(this);

        TestPlayer(int uid) {
            setUid(uid);
        }

        @Override
        public QuestManager getQuestManager() {
            return quests.manager();
        }

        @Override public TeamManager getTeamManager() { return team; }

        @Override
        public void sendPacket(BasePacket packet) {}
    }
}
