package emu.grasscutter.game.avatar;

import emu.grasscutter.data.excels.avatar.AvatarSkillDepotData.SpecialProudSkillOpens;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.player.PlayerProgressManager;
import java.util.List;

/**
 * Resolves the unlock requirement for a special proud skill.
 *
 * <p>Resource entries describe their requirement with an unlock-condition descriptor and a
 * list of quest IDs. The quest IDs are the dynamic parameters of the requirement: when they are
 * present, every referenced quest must be finished. Entries without any requirement remain
 * legacy-unconditional, while entries carrying an unknown condition without quest IDs fail
 * closed.
 */
public final class ProudSkillUnlockRequirements {
    private ProudSkillUnlockRequirements() {}

    /**
     * Checks whether the given special proud skill entry is unlocked for the player.
     *
     * @param player the owning player, used to query quest progress
     * @param openData the special proud skill entry from the avatar skill depot
     * @return {@code true} when the entry has no requirement or all required quests are finished
     */
    public static boolean areSatisfied(Player player, SpecialProudSkillOpens openData) {
        if (openData == null || openData.getProudSkillGroupId() <= 0) return false;
        if (openData.hasQuestRequirements()) {
            return areQuestsFinished(player, openData.getQuestIds());
        }
        return !openData.hasUnlockCondition();
    }

    private static boolean areQuestsFinished(Player player, List<Integer> questIds) {
        PlayerProgressManager progress = player == null ? null : player.getProgressManager();
        if (progress == null) return false;
        for (Integer questId : questIds) {
            if (questId == null || questId <= 0 || !progress.isQuestFinished(questId)) return false;
        }
        return true;
    }
}
