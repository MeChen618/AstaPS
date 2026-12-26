package emu.grasscutter.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.AbilityMetaUpdateTpsWeaponAmmunitionOuterClass.AbilityMetaUpdateTpsWeaponAmmunition;
import emu.grasscutter.net.proto.ActivityInfoOuterClass.ActivityInfo;
import emu.grasscutter.net.proto.AvatarDataNotifyOuterClass.AvatarDataNotify;
import emu.grasscutter.net.proto.AvatarEnterSceneInfoOuterClass.AvatarEnterSceneInfo;
import emu.grasscutter.net.proto.AvatarEquipAffixInfoOuterClass.AvatarEquipAffixInfo;
import emu.grasscutter.net.proto.AvatarInfoOuterClass.AvatarInfo;
import emu.grasscutter.net.proto.BeyondLocalRoleStatusSlotDataOuterClass.BeyondLocalRoleStatusSlotData;
import emu.grasscutter.net.proto.BirthdayOuterClass.Birthday;
import emu.grasscutter.net.proto.GetActivityInfoReqOuterClass.GetActivityInfoReq;
import emu.grasscutter.net.proto.SceneAvatarInfoOuterClass.SceneAvatarInfo;
import emu.grasscutter.net.proto.SceneTeamAvatarOuterClass.SceneTeamAvatar;
import emu.grasscutter.net.proto.SceneWeaponInfoOuterClass.SceneWeaponInfo;
import emu.grasscutter.net.proto.TpsEquipChangeNotifyOuterClass.TpsEquipChangeNotify;
import emu.grasscutter.net.proto.TpsWeapon._TpsWeapon;
import emu.grasscutter.tools.protocol.SerializableProtobufList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Pins descriptor-based 7.3 Java generation against the protobuf runtime used by AstaPS. */
public final class ProtocolGenerationTest {
    @Test
    public void generatedMessagesKeepDescriptorsAndRoundTrip() throws Exception {
        var birthday = Birthday.newBuilder().setMonth(10).setDay(5).build();
        var decoded = Birthday.parseFrom(birthday.toByteArray());

        assertEquals(10, decoded.getMonth());
        assertEquals(5, decoded.getDay());
        assertEquals("Birthday.proto", Birthday.getDescriptor().getFile().getName());

        // An unnamed enum must stay reachable through its named parent.
        var slot = BeyondLocalRoleStatusSlotData.getDescriptor().findFieldByNumber(2);
        assertEquals("AIFHODMHPFG.proto", slot.getEnumType().getFile().getName());
        assertEquals("AIFHODMHPFG_FIRST_SLOT", slot.getEnumType().findValueByNumber(3).getName());

        var tpsNotify = TpsEquipChangeNotify.newBuilder().setAvatarGuid(123456789L).build();
        var decodedTpsNotify = TpsEquipChangeNotify.parseFrom(tpsNotify.toByteArray());
        assertEquals(123456789L, decodedTpsNotify.getAvatarGuid());
        assertEquals(
                "TpsEquipChangeNotify.proto",
                TpsEquipChangeNotify.getDescriptor().getFile().getName());
        assertEquals(
                "SceneWeaponInfo.proto",
                TpsEquipChangeNotify.getDescriptor()
                        .getFile()
                        .getDependencies()
                        .getFirst()
                        .getName());

        var ammunitionDescriptor = AbilityMetaUpdateTpsWeaponAmmunition.getDescriptor().getFile();
        assertEquals("AbilityMetaUpdateTpsWeaponAmmunition.proto", ammunitionDescriptor.getName());
        assertEquals(
                "TpsWeaponAccessoryInfo.proto",
                ammunitionDescriptor.getDependencies().get(2).getName());
        assertEquals(
                5,
                ammunitionDescriptor
                        .getDependencies()
                        .get(2)
                        .findMessageTypeByName("TpsWeaponAccessoryInfo")
                        .findFieldByName("ammunition_type")
                        .getNumber());

        assertEquals(37, AvatarInfo.getDescriptor().findFieldByName("weapon_list").getNumber());
        assertEquals(
                31, SceneAvatarInfo.getDescriptor().findFieldByName("weapon_list").getNumber());
        assertEquals(
                1758, SceneTeamAvatar.getDescriptor().findFieldByName("weapon_list").getNumber());
        assertEquals(
                9, AvatarEnterSceneInfo.getDescriptor().findFieldByName("weapon_list").getNumber());
        assertEquals(
                12, SceneWeaponInfo.getDescriptor().findFieldByName("ammunition_list").getNumber());
        assertEquals(
                2, _TpsWeapon.getDescriptor().findFieldByName("accessory_id_list").getNumber());
    }

    @Test
    public void activityMessagesUseTheClientFieldNumbers() throws Exception {
        assertEquals(29645, PacketOpcodes.GetActivityInfoReq);

        // Activity IDs 5001 and 5003 on the 7.3 packed field 8.
        var request = GetActivityInfoReq.parseFrom(HexFormat.of().parseHex("420489278b27"));
        assertEquals(List.of(5001, 5003), request.getActivityIdListList());

        assertEquals(4, ActivityInfo.getDescriptor().findFieldByName("meet_cond_list").getNumber());
    }

    @Test
    public void nestedBuilderBuildThenToBuilderKeepsTheOriginalListIsolated() {
        var original =
                AvatarInfo.newBuilder()
                        .addEquipAffixListBuilder()
                        .setEquipAffixId(100)
                        .setLeftCdTime(20)
                        .build();
        var originalBytes = original.toByteArray();

        var modified =
                original.toBuilder()
                        .addEquipAffixList(
                                AvatarEquipAffixInfo.newBuilder()
                                        .setEquipAffixId(200)
                                        .setLeftCdTime(40))
                        .build();

        assertEquals(1, original.getEquipAffixListCount());
        assertEquals(100, original.getEquipAffixList(0).getEquipAffixId());
        assertArrayEquals(originalBytes, original.toByteArray());
        assertEquals(2, modified.getEquipAffixListCount());
        assertEquals(200, modified.getEquipAffixList(1).getEquipAffixId());
    }

    @Test
    public void makeMutableCopyReturnsAModifiableCopy() {
        var immutable =
                SerializableProtobufList.makeImmutableCopy(
                        SerializableProtobufList.<AvatarEquipAffixInfo>emptyList(
                                AvatarEquipAffixInfo.class));
        var mutable = SerializableProtobufList.makeMutableCopy(immutable);

        mutable.add(AvatarEquipAffixInfo.getDefaultInstance());

        assertEquals(1, mutable.size());
        assertFalse(immutable.isModifiable());
    }

    @Test
    public void addAllAvatarListRejectsNullElementsWithoutCorruptingTheBuilder() {
        var builder = AvatarDataNotify.newBuilder();
        var avatar = AvatarInfo.getDefaultInstance();

        assertThrows(
                NullPointerException.class,
                () -> builder.addAllAvatarList(Arrays.asList(avatar, null)));
        assertEquals(0, builder.getAvatarListCount());
        assertEquals(0, builder.build().toByteArray().length);

        var valid = AvatarDataNotify.newBuilder().addAllAvatarList(List.of(avatar)).build();
        assertEquals(List.of(avatar), valid.getAvatarListList());
        valid.toByteArray();
    }
}
