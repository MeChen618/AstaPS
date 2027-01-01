package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.MessageLite;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.net.proto.PacketHeadOuterClass.PacketHead;
import java.util.ArrayList;
import java.util.List;

/** Pack complete login entries, preserving the snapshot when it fits in one message. */
final class PacketPayloadChunker {
    // GameServer uses MTU 1400. The bundled writer has 32 bytes of overhead and up to 255
    // fragments. Check the configured writer in LoginPacketChunkingTest when upgrading it.
    static final int MAX_KCP_PACKET_BYTES = (1400 - 32) * 255;
    // BasePacket.build writes 12 framing bytes plus the sequence and time header.
    static final int MAX_PAYLOAD_BYTES =
            MAX_KCP_PACKET_BYTES - 12
                    - PacketHead.newBuilder()
                            .setClientSequenceId(-1)
                            .setSentMs(-1L)
                            .build()
                            .getSerializedSize();

    private PacketPayloadChunker() {}

    static <T extends MessageLite> List<List<T>> chunk(
            List<T> entries, int field, int updateField, int metadataBytes, int maxPayloadBytes) {
        if (entries.isEmpty()) return List.of(List.of());
        // Use the larger envelope for both packet types. For inventory the initial envelope
        // includes the weight limit, while the update only has the store type.
        int entryField = Math.max(field, updateField);
        int hardLimit = MAX_PAYLOAD_BYTES - metadataBytes;
        int budget = Math.max(1, Math.min(maxPayloadBytes, MAX_PAYLOAD_BYTES) - metadataBytes);
        var chunks = new ArrayList<List<T>>();
        int start = 0;
        int used = 0;
        for (int i = 0; i < entries.size(); i++) {
            int size = CodedOutputStream.computeMessageSize(entryField, entries.get(i));
            if (size > hardLimit) {
                // A single protobuf message cannot be subdivided. Preserve the original send
                // rather than delivering a misleading partial snapshot or omitting an entry.
                Grasscutter.getLogger().warn(
                        "Login entry needs {} bytes, above the {} byte limit. Keeping original packet.",
                        size, hardLimit);
                return List.of(entries);
            }
            if (i > start && size > budget - used) {
                chunks.add(entries.subList(start, i));
                start = i;
                used = 0;
            }
            used += size;
        }
        chunks.add(entries.subList(start, entries.size()));
        return chunks;
    }
}
