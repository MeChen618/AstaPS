package emu.grasscutter.game.chat;

import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.game.home.GameHome;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.systems.TestPlayers;
import emu.grasscutter.game.systems.TestPlayers.TestPlayer;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.proto.SetPlayerSignatureReqOuterClass.SetPlayerSignatureReq;
import emu.grasscutter.net.proto.SetPlayerSignatureRspOuterClass.SetPlayerSignatureRsp;
import emu.grasscutter.plugin.PluginManager;
import emu.grasscutter.server.event.EventHandler;
import emu.grasscutter.server.event.HandlerPriority;
import emu.grasscutter.server.event.player.PlayerChatEvent;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.recv.HandlerSetPlayerSignatureReq;
import emu.grasscutter.server.packet.send.PacketPrivateChatNotify;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import sun.misc.Unsafe;

@ExtendWith(ServerResourceFixture.class)
class SocialAdjustmentTest {
    @Test
    void privateMessagesAndEmotesReachOnlyTheRetargetedRecipient() throws Exception {
        var server = TestPlayers.server();
        var sender = new TestPlayer(server, 700011);
        var original = new TestPlayer(server, 700012);
        var redirected = new TestPlayer(server, 700013);
        var chat = new ChatSystem(server);

        var unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        var plugins = (PluginManager) ((Unsafe) unsafeField.get(null)).allocateInstance(PluginManager.class);
        var handlers = PluginManager.class.getDeclaredField("handlers");
        handlers.setAccessible(true);
        handlers.set(plugins, new LinkedHashMap<>());
        plugins.registerListener(new EventHandler<>(PlayerChatEvent.class)
                .priority(HandlerPriority.NORMAL).listener(event -> event.setTo(redirected)));
        var installed = Grasscutter.class.getDeclaredField("pluginManager");
        installed.setAccessible(true);
        var previous = installed.get(null);
        installed.set(null, plugins);
        try {
            chat.sendPrivateMessage(sender, original.getUid(), "test message");
            chat.sendPrivateMessage(sender, original.getUid(), 5);
        } finally {
            installed.set(null, previous);
        }

        assertTrue(original.sent.isEmpty());
        assertEquals(2, sender.sent.size());
        assertEquals(2, redirected.sent.size());
        for (BasePacket packet : redirected.sent) {
            assertEquals(redirected.getUid(), ((PacketPrivateChatNotify) packet).getChatInfo().getToUid());
        }
    }

    @Test
    void emptySignatureIsSavedAndAcknowledged() throws Exception {
        var packets = new ArrayList<BasePacket>();
        var player = new RecordingPlayer();
        var session = new GameSession(null) {
            @Override
            public void send(BasePacket packet) {
                packets.add(packet);
            }
        };
        session.setPlayer(player);
        player.setSignature("previous signature");

        var request = SetPlayerSignatureReq.getDefaultInstance().toByteArray();
        new HandlerSetPlayerSignatureReq().handle(session, null, request);

        assertEquals("", player.getSignature());
        assertEquals(1, player.saves);
        assertEquals("", SetPlayerSignatureRsp.parseFrom(packets.getLast().getData()).getSignature());
    }

    private static final class RecordingPlayer extends Player {
        int saves;

        @Override
        public Optional<GameHome> tryGetHome() {
            return Optional.empty();
        }

        @Override
        public void save() {
            saves++;
        }
    }
}
