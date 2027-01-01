package emu.grasscutter.server.packet.send;

import static emu.grasscutter.config.Configuration.GAME_OPTIONS;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.systems.ArtifactTransmuterSystem;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.ItemOuterClass.Item;
import emu.grasscutter.net.proto.PlayerStoreNotifyOuterClass.PlayerStoreNotify;
import emu.grasscutter.net.proto.StoreItemChangeNotifyOuterClass.StoreItemChangeNotify;
import emu.grasscutter.net.proto.StoreTypeOuterClass.StoreType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public class PacketPlayerStoreNotify extends BasePacket {

    public PacketPlayerStoreNotify(Player player) {
        this(player, collectItems(player));
    }

    private PacketPlayerStoreNotify(Player player, Collection<Item> items) {
        super(PacketOpcodes.PlayerStoreNotify);

        this.buildHeader(2);

        this.setData(envelope().addAllItemList(items).build());

        // Official login burst near StoreWeightLimit: FLIJ Offer + empty companion.
        // Delay must outlast cold-start onLogin. Use isConnected (not isActive): ACTIVE is only
        // set at the very end of onLogin, and isActive()-at-1s previously skipped → TxtItemName.
        ArtifactTransmuterSystem.clearLoginOfferFlag(player.getUid());
        var server = Grasscutter.getGameServer();
        if (server != null && server.getScheduler() != null) {
            server.getScheduler()
                    .scheduleDelayedTask(
                            () -> {
                                try {
                                    if (player.getSession() != null
                                            && player.getSession().isConnected()) {
                                        ArtifactTransmuterSystem.sendLoginNotifyOnce(player);
                                    } else {
                                        Grasscutter.getLogger()
                                                .warn(
                                                        "ArtifactTransmuter login Offer skipped uid={} (no session)",
                                                        player.getUid());
                                    }
                                } catch (Throwable t) {
                                    Grasscutter.getLogger()
                                            .warn(
                                                    "ArtifactTransmuter login Offer failed uid={}: {}",
                                                    player.getUid(),
                                                    t.toString());
                                }
                            },
                            8);
        }
    }

    private static PlayerStoreNotify.Builder envelope() {
        return PlayerStoreNotify.newBuilder()
                .setStoreType(StoreType.StoreType_STORE_PACK)
                .setWeightLimit(GAME_OPTIONS.inventoryLimits.all);
    }

    /**
     * Builds the initial {@code PlayerStoreNotify} plus any follow-up {@code StoreItemChangeNotify}
     * chunks needed to stay below KCP's 255-fragment limit.
     */
    public static List<BasePacket> buildPackets(Player player) {
        return buildPackets(player, PacketPayloadChunker.MAX_PAYLOAD_BYTES);
    }

    static List<BasePacket> buildPackets(Player player, int maxPayloadBytes) {
        var chunks =
                PacketPayloadChunker.chunk(
                        collectItems(player),
                        PlayerStoreNotify.ITEM_LIST_FIELD_NUMBER,
                        StoreItemChangeNotify.ITEM_LIST_FIELD_NUMBER,
                        envelope().build().getSerializedSize(),
                        maxPayloadBytes);
        var packets = new ArrayList<BasePacket>(chunks.size());
        packets.add(new PacketPlayerStoreNotify(player, chunks.get(0)));
        for (int i = 1; i < chunks.size(); i++) {
            packets.add(PacketStoreItemChangeNotify.fromProtos(chunks.get(i)));
        }
        return packets;
    }

    private static List<Item> collectItems(Player player) {
        var items = new ArrayList<Item>();
        for (GameItem item : player.getInventory()) {
            items.add(item.toProto());
        }
        return items;
    }
}
