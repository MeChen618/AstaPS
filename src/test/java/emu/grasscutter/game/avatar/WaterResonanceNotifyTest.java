package emu.grasscutter.game.avatar;

import static emu.grasscutter.game.props.FightProperty.FIGHT_PROP_CUR_ATTACK;
import static emu.grasscutter.game.props.FightProperty.FIGHT_PROP_CUR_HP;
import static emu.grasscutter.game.props.FightProperty.FIGHT_PROP_MAX_HP;
import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.config.ConfigGlobalCombat;
import emu.grasscutter.data.binout.AbilityModifier;
import emu.grasscutter.data.common.DynamicFloat;
import emu.grasscutter.game.ability.AbilityMaxHpRatioHelper;
import emu.grasscutter.game.entity.EntityAvatar;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.player.TeamManager;
import emu.grasscutter.game.props.ElementType;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.world.TestWorld;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.proto.AvatarFightPropNotifyOuterClass.AvatarFightPropNotify;
import emu.grasscutter.net.proto.EntityFightPropUpdateNotifyOuterClass.EntityFightPropUpdateNotify;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketAvatarFightPropNotify;
import emu.grasscutter.server.packet.send.PacketEntityFightPropUpdateNotify;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(ServerResourceFixture.class)
final class WaterResonanceNotifyTest {
    private static final AtomicInteger NEXT_UID = new AtomicInteger(99039900);

    private static class Observer extends Player {
        final TeamManager team = new TeamManager(this);
        final List<BasePacket> packets = new CopyOnWriteArrayList<>();

        Observer() {
            setUid(NEXT_UID.incrementAndGet());
            setSession(new GameSession(null) {
                @Override
                public void send(BasePacket packet) {
                    packets.add(packet);
                }
            });
        }

        @Override
        public boolean hasSentLoginPackets() {
            return true;
        }

        @Override
        public TeamManager getTeamManager() {
            return team;
        }

        @Override
        public void sendPacket(BasePacket packet) {
            packets.add(packet);
        }

        List<BasePacket> hpUpdates() {
            return packets.stream().filter(PacketEntityFightPropUpdateNotify.class::isInstance).toList();
        }
    }

    private final Observer owner = new Observer();
    private final Observer guest = new Observer();
    private ConfigGlobalCombat oldCombat;
    private Avatar avatar;
    private EntityAvatar entity;

    @BeforeEach
    void setup() throws Exception {
        oldCombat = GameData.getConfigGlobalCombat();
        var world = TestWorld.create(owner);
        var scene = new TestWorld.TestScene(world, 3, SceneType.SCENE_WORLD);
        scene.getPlayers().add(owner);
        scene.getPlayers().add(guest);
        avatar = AvatarStatePersistTest.newAvatar();
        avatar.setOwner(owner);
        owner.getAvatars().getAvatars().put(avatar.getAvatarId(), avatar);
        entity = new EntityAvatar(scene, avatar);
        owner.team.getActiveTeam().add(entity);
        owner.team.getTeamResonances().add(ElementType.Water.getTeamResonanceId());
        owner.packets.clear();
        guest.packets.clear();
    }

    @AfterEach
    void cleanup() {
        GameData.setConfigGlobalCombat(oldCombat);
        Avatar.clearFightPropNotifyState(owner);
        if (entity != null) AbilityMaxHpRatioHelper.clear(entity);
    }

    @Test
    void unchangedRecalcsDoNotResendHp() {
        avatar.recalcStats();
        owner.packets.clear();
        guest.packets.clear();
        for (int i = 0; i < 20; ++i) avatar.recalcStats();
        assertEquals(625f, avatar.getFightProperty(FIGHT_PROP_MAX_HP));
        assertTrue(owner.hpUpdates().isEmpty());
        assertTrue(guest.hpUpdates().isEmpty());
    }

    @Test
    void changedMaxReachesOwnerAndGuestOnce() throws Exception {
        avatar.setFightProperty(FIGHT_PROP_CUR_HP, 250f);
        avatar.recalcStats();
        var full = owner.packets.stream()
                .filter(PacketAvatarFightPropNotify.class::isInstance)
                .toList();
        assertEquals(1, full.size());
        var props = AvatarFightPropNotify.parseFrom(full.getFirst().getData()).getFightPropMapMap();
        assertEquals(625f, props.get(FIGHT_PROP_MAX_HP.getId()));
        assertEquals(312.5f, props.get(FIGHT_PROP_CUR_HP.getId()));
        for (var observer : List.of(owner, guest)) {
            assertEquals(1, observer.hpUpdates().size());
            var hp = EntityFightPropUpdateNotify.parseFrom(observer.hpUpdates().getFirst().getData());
            assertEquals(entity.getId(), hp.getEntityId());
            assertEquals(625f, hp.getFightPropMapMap().get(FIGHT_PROP_MAX_HP.getId()));
            assertEquals(312.5f, hp.getFightPropMapMap().get(FIGHT_PROP_CUR_HP.getId()));
        }
        assertTrue(guest.packets.stream().noneMatch(PacketAvatarFightPropNotify.class::isInstance));
    }

    @Test
    void ratioAndResonanceOnlyPublishFinalHp() throws Exception {
        var modifier = new AbilityModifier();
        modifier.properties = new AbilityModifier.AbilityModifierProperty();
        modifier.properties.Actor_MaxHPRatio = new DynamicFloat(0.2f);
        AbilityMaxHpRatioHelper.onModifierAdded(null, "test", modifier, entity);
        assertEquals(750f, avatar.getFightProperty(FIGHT_PROP_MAX_HP));
        assertEquals(1, guest.hpUpdates().size());
        var hp = EntityFightPropUpdateNotify.parseFrom(guest.hpUpdates().getFirst().getData());
        assertEquals(750f, hp.getFightPropMapMap().get(FIGHT_PROP_MAX_HP.getId()));
        avatar.recalcStats();
        assertEquals(1, guest.hpUpdates().size());
        AbilityMaxHpRatioHelper.onModifierRemoved(null, "test", entity);
        assertEquals(625f, avatar.getFightProperty(FIGHT_PROP_MAX_HP));
        assertEquals(2, guest.hpUpdates().size());
    }

    @Test
    void benchDoesNotReceiveTheBonus() {
        owner.team.getActiveTeam().clear();
        avatar.recalcStats();
        assertEquals(500f, avatar.getFightProperty(FIGHT_PROP_MAX_HP));
        assertTrue(owner.hpUpdates().isEmpty());
        assertTrue(guest.hpUpdates().isEmpty());
    }

    @Test
    void unrelatedStatsStillReachTheOwnerWithUnchangedHp() throws Exception {
        avatar.recalcStats();
        Avatar.clearFightPropNotifyState(owner);
        owner.packets.clear();
        var attack = FIGHT_PROP_CUR_ATTACK;
        avatar.getFightPropOverrides().put(attack.getId(), 123f);
        avatar.recalcStats();
        var packet = owner.packets.stream()
                .filter(PacketAvatarFightPropNotify.class::isInstance)
                .findFirst().orElseThrow();
        var props = AvatarFightPropNotify.parseFrom(packet.getData()).getFightPropMapMap();
        assertEquals(123f, props.get(attack.getId()));
        assertEquals(625f, props.get(FIGHT_PROP_MAX_HP.getId()));
        assertTrue(owner.hpUpdates().isEmpty());
    }

    @Test
    void noResonanceDoesNotAddHp() {
        owner.team.getTeamResonances().clear();
        avatar.recalcStats();
        assertEquals(500f, avatar.getFightProperty(FIGHT_PROP_MAX_HP));
        assertTrue(owner.hpUpdates().isEmpty());
        assertTrue(guest.hpUpdates().isEmpty());
    }
}
