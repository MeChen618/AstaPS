package emu.grasscutter.game.ability;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.game.avatar.Avatar;
import emu.grasscutter.game.entity.EntityAvatar;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.ElementType;
import emu.grasscutter.game.props.FightProperty;
import emu.grasscutter.server.packet.send.PacketEntityFightPropUpdateNotify;
import it.unimi.dsi.fastutil.ints.IntSet;
import java.util.List;

public final class WaterResonanceHelper {
    private static final float HP_BONUS = 0.25f;
    private static final ThreadLocal<Boolean> IN_APPLY =
            ThreadLocal.withInitial(() -> Boolean.FALSE);

    private WaterResonanceHelper() {}

    public static boolean hasWaterResonance(Player player) {
        if (player == null || player.getTeamManager() == null) {
            return false;
        }
        IntSet intSet = player.getTeamManager().getTeamResonances();
        return intSet != null && intSet.contains(ElementType.Water.getTeamResonanceId());
    }

    public static void refresh(Player player) {
        if (player == null || player.getTeamManager() == null) {
            return;
        }
        try {
            for (EntityAvatar entityAvatar : player.getTeamManager().getActiveTeam()) {
                if (entityAvatar == null || entityAvatar.getAvatar() == null) continue;
                entityAvatar.getAvatar().recalcStats(true);
            }
        } catch (Throwable throwable) {
            Grasscutter.getLogger()
                    .warn("WaterResonance refresh failed: {}", (Object) throwable.toString());
        }
    }

    public static void afterRecalc(Avatar avatar) {
        // Callers outside Avatar.recalcStats have no pre-recalc snapshot.
        afterRecalc(avatar, Float.NaN, Float.NaN);
        if (avatar != null && hasWaterResonance(avatar.getPlayer()) && avatar.getAsEntity() != null) {
            avatar.queueFightPropNotify();
        }
    }

    public static void afterRecalc(Avatar avatar, float previousMaxHp, float previousHp) {
        if (avatar == null || IN_APPLY.get()) return;
        Player player = avatar.getPlayer();
        if (!hasWaterResonance(player)) return;
        EntityAvatar entity = findEntity(player, avatar);
        if (entity == null) return;

        IN_APPLY.set(Boolean.TRUE);
        try {
            float maxHp = avatar.getFightProperty(FightProperty.FIGHT_PROP_MAX_HP);
            float hp = avatar.getFightProperty(FightProperty.FIGHT_PROP_CUR_HP);
            if (maxHp <= 1f || Float.isNaN(maxHp)) return;

            float boostedMaxHp = maxHp * (1f + HP_BONUS);
            float fraction = hp > 0f ? Math.min(1f, hp / maxHp) : 1f;
            float boostedHp = boostedMaxHp * fraction;
            avatar.setFightProperty(FightProperty.FIGHT_PROP_MAX_HP, boostedMaxHp);
            avatar.setFightProperty(FightProperty.FIGHT_PROP_CUR_HP, boostedHp);
            entity.setFightProperty(FightProperty.FIGHT_PROP_MAX_HP, boostedMaxHp);
            entity.setFightProperty(FightProperty.FIGHT_PROP_CUR_HP, boostedHp);

            // Recalculation rebuilds the props from scratch. Always apply the bonus, but
            // compare against the values before the rebuild, not the unboosted maximum.
            if (boostedMaxHp == previousMaxHp && boostedHp == previousHp) return;

            var update = new PacketEntityFightPropUpdateNotify(
                    entity, List.of(FightProperty.FIGHT_PROP_MAX_HP, FightProperty.FIGHT_PROP_CUR_HP));
            player.sendPacket(update);
            var scene = entity.getScene();
            if (scene != null) scene.broadcastPacketToOthers(player, update);
        } catch (Throwable throwable) {
            Grasscutter.getLogger()
                    .warn("WaterResonance afterRecalc failed: {}", throwable.toString());
        } finally {
            IN_APPLY.set(Boolean.FALSE);
        }
    }

    private static EntityAvatar findEntity(Player player, Avatar avatar) {
        for (EntityAvatar entityAvatar : player.getTeamManager().getActiveTeam()) {
            if (entityAvatar == null
                    || entityAvatar.getAvatar() == null
                    || entityAvatar.getAvatar().getGuid() != avatar.getGuid()) continue;
            return entityAvatar;
        }
        return null;
    }
}
