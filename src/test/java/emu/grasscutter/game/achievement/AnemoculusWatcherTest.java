package emu.grasscutter.game.achievement;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.GlobalWatcherConfigData;
import emu.grasscutter.data.excels.achievement.AchievementData;
import emu.grasscutter.data.excels.codex.PushTipsConfigData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.player.PushTipsManager;
import emu.grasscutter.game.props.WatcherTriggerType;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.WatcherAllDataNotifyOuterClass.WatcherAllDataNotify;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@ExtendWith(ServerResourceFixture.class)
final class AnemoculusWatcherTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void firstUnlockRefreshesOnlyOnceAndPreservesUnrelatedWatchers(boolean byType) throws Exception {
        var gson = new Gson();
        var tips = GameData.getPushTipsConfigDataMap();
        var watchers = GameData.getGlobalWatcherConfigDataMap();
        var achievements = GameData.getAchievementDataMap();
        var previousTip = tips.put(1037, gson.fromJson(
                "{pushTipsId:1037,watcherId:8001}", PushTipsConfigData.class));
        var previousWatcher = watchers.put(8001, gson.fromJson(
                "{id:8001,triggerConfig:{triggerType:'TRIGGER_WIND_CRYSTAL'},progress:1}",
                GlobalWatcherConfigData.class));
        var otherTip = tips.put(99001, gson.fromJson(
                "{pushTipsId:99001,watcherId:99002}", PushTipsConfigData.class));
        var otherWatcher = watchers.put(99002, gson.fromJson("{id:99002}", GlobalWatcherConfigData.class));
        var otherAchievement = achievements.put(899008, gson.fromJson("{id:899008}", AchievementData.class));
        try {
            var player = new RecordingPlayer();
            AchievementWatchers.sendAll(player);
            var expected = new ArrayList<>(player.snapshot());
            assertTrue(expected.remove(Integer.valueOf(8001)));
            assertTrue(expected.containsAll(List.of(99002, 899008)));
            player.sent.clear();

            for (int i = 0; i < 2; i++) {
                if (byType) {
                    AchievementWatchers.onTypeEvent(
                            player, WatcherTriggerType.TRIGGER_WIND_CRYSTAL.getValue(), List.of(), 1);
                } else {
                    AchievementWatchers.onWatcherEvent(player, 8001, 1);
                }
            }

            assertEquals(1, player.saves);
            assertEquals(PushTipsManager.STATE_START, PushTipsManager.of(player).states().get(1037));
            assertTrue(player.sent.stream().allMatch(packet -> packet.getOpcode() > 0));
            assertEquals(expected, player.snapshot());
        } finally {
            restore(tips, 1037, previousTip);
            restore(watchers, 8001, previousWatcher);
            restore(tips, 99001, otherTip);
            restore(watchers, 99002, otherWatcher);
            restore(achievements, 899008, otherAchievement);
        }
    }

    private static <T> void restore(java.util.Map<Integer, T> map, int id, T previous) {
        if (previous == null) map.remove(id);
        else map.put(id, previous);
    }

    private static final class RecordingPlayer extends Player {
        final Achievements achievements = Achievements.of().achievementList(new HashMap<>()).build();
        final List<BasePacket> sent = new ArrayList<>();
        int saves;

        @Override
        public Achievements getAchievements() {
            return achievements;
        }

        @Override
        public void save() {
            saves++;
        }

        @Override
        public void sendPacket(BasePacket packet) {
            sent.add(packet);
        }

        List<Integer> snapshot() throws Exception {
            var snapshots = sent.stream()
                    .filter(packet -> packet.getOpcode() == PacketOpcodes.WatcherAllDataNotify)
                    .toList();
            assertEquals(1, snapshots.size());
            return WatcherAllDataNotify.parseFrom(snapshots.getFirst().getData()).getWatcherListList();
        }
    }
}
