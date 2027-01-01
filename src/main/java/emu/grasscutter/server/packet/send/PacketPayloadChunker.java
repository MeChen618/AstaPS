package emu.grasscutter.server.packet.send;

import com.google.protobuf.MessageLite;
import java.util.ArrayList;
import java.util.List;

/**
 * Splits large repeated protobuf lists into KCP-safe chunks so individual packets stay well below
 * java-Kcp's 255-fragment ceiling (~349 KB at MTU 1400).
 */
final class PacketPayloadChunker {
    /** Per-element protobuf repeated-message framing overhead (field tag + length varint). */
    private static final int ENTRY_OVERHEAD_BYTES = 8;

    private PacketPayloadChunker() {}

    static <T extends MessageLite> List<List<T>> chunk(List<T> entries, int maxPayloadBytes) {
        if (entries == null || entries.isEmpty()) {
            return List.of(List.of());
        }
        int budget = Math.max(1, maxPayloadBytes);
        var chunks = new ArrayList<List<T>>();
        var current = new ArrayList<T>();
        int currentBytes = 0;

        for (T entry : entries) {
            int entryBytes = entry.getSerializedSize() + ENTRY_OVERHEAD_BYTES;
            if (!current.isEmpty() && currentBytes + entryBytes > budget) {
                chunks.add(current);
                current = new ArrayList<>();
                currentBytes = 0;
            }
            current.add(entry);
            currentBytes += entryBytes;
        }
        if (!current.isEmpty()) {
            chunks.add(current);
        }
        return chunks;
    }
}
