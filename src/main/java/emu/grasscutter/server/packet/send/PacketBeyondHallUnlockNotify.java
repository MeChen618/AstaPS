package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.BeyondHallUnlockNotifyOuterClass.BeyondHallUnlockNotify;
import java.util.List;

/** Built-in private themes offered by this local server; this is distinct from archive metadata. */
public final class PacketBeyondHallUnlockNotify extends BasePacket {
    private static final List<Integer> NATIVE_TEMPLATE_IDS =
            List.of(1, 2, 11, 12, 13, 14, 15, 16, 17, 18, 19);

    public PacketBeyondHallUnlockNotify() {
        super(PacketOpcodes.BeyondHallUnlockNotify);
        setData(
                BeyondHallUnlockNotify.newBuilder()
                        .addAllTemplateIdList(NATIVE_TEMPLATE_IDS));
    }
}
