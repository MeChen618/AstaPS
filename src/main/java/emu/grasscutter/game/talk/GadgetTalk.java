package emu.grasscutter.game.talk;

import emu.grasscutter.data.excels.TalkConfigData;
import emu.grasscutter.data.excels.TalkConfigData.TalkExecParam;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.world.Scene;
import emu.grasscutter.scripts.constants.EventType;
import emu.grasscutter.scripts.data.ScriptArgs;

/** Apply authored gadget dialogue actions only to the marked live entity. */
final class GadgetTalk {
    private GadgetTalk() {}

    static boolean hasStateAction(TalkConfigData data) {
        return data != null && "TALK_GADGET".equals(data.getLoadType()) && data.getFinishExec() != null
                && data.getFinishExec().stream()
                        .anyMatch(e -> e != null && e.getType() == TalkExec.TALK_EXEC_SET_GADGET_STATE);
    }

    static EntityGadget target(Scene scene, TalkConfigData data, int id) {
        if (scene == null || id <= 0 || scene.getScriptManager().isDestroyed()) return null;
        var marks = data.getExtraLoadMarkId();
        if (marks == null || !marks.isJsonArray() || marks.getAsJsonArray().size() != 2) return null;
        var row = marks.getAsJsonArray();
        if (!(scene.getEntities().get(id) instanceof EntityGadget gadget)
                || gadget.getScene() != scene || gadget.getConfigId() <= 0 || gadget.getGroupId() <= 0)
            return null;
        // The order in TalkExcel is config first, then group.
        if (!row.get(0).isJsonPrimitive() || !row.get(1).isJsonPrimitive()
                || !Integer.toString(gadget.getConfigId()).equals(row.get(0).getAsString())
                || !Integer.toString(gadget.getGroupId()).equals(row.get(1).getAsString())) return null;
        return gadget;
    }

    static boolean validActions(TalkConfigData data) {
        for (var action : data.getFinishExec()) {
            if (action == null) return false;
            if (action.getType() != TalkExec.TALK_EXEC_SET_GADGET_STATE) continue;
            var args = action.getParam();
            if (args == null || args.length == 0 || args[0] == null) return false;
            for (int i = 1; i < args.length; i++)
                if (args[i] != null && !args[i].isBlank()) return false;
            try {
                if (Integer.parseInt(args[0].trim()) < 0) return false;
            } catch (NumberFormatException invalid) {
                return false;
            }
        }
        return true;
    }

    static void apply(Player player, EntityGadget gadget, int talkId, TalkExecParam action) {
        int state = Integer.parseInt(action.getParam()[0].trim());
        var scene = gadget.getScene();
        if (gadget.changeTalkState(state)) scene.updateEntity(gadget);
        if (state == 0) return;
        var team = player.getTeamManager();
        var avatar = team == null ? null : team.getCurrentAvatarEntity();
        scene.getScriptManager().callEvent(
                new ScriptArgs(gadget.getGroupId(), EventType.EVENT_GADGETTALK_DONE,
                        gadget.getConfigId(), state)
                        .setEventSource(talkId)
                        .setSourceEntityId(gadget.getId())
                        .setTargetEntityId(avatar == null ? 0 : avatar.getId()));
    }
}
