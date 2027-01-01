package emu.grasscutter.scripts;

import emu.grasscutter.game.entity.EntityAvatar;
import emu.grasscutter.game.entity.EntityClientGadget;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.world.Scene;
import emu.grasscutter.scripts.constants.EventType;
import emu.grasscutter.scripts.data.ScriptArgs;
import org.luaj.vm2.LuaUserdata;
import org.luaj.vm2.LuaValue;

/** A per-callback snapshot. LuaJ still needs the ScriptLib object as the Java method receiver. */
final class SceneCallContext extends LuaUserdata {
    private final LuaValue receiver;
    private final int uid, owner, group, source, target;

    SceneCallContext(LuaValue receiver, Scene scene, int group, ScriptArgs event) {
        super(receiver.touserdata());
        this.receiver = receiver;
        this.group = group;
        owner = scene.getHost() == null ? 0 : scene.getHost().getUid();
        source = event == null ? 0 : event.source_eid;
        target = event == null ? 0 : event.target_eid;
        uid = resolvePlayer(scene, event);
    }

    private static Player player(Scene scene, int id) {
        if (id == 0) return null;
        var entity = scene.getEntities().get(id);
        if (entity instanceof EntityAvatar avatar) return avatar.getPlayer();
        if (entity instanceof EntityClientGadget gadget) return gadget.getOwner();
        return null;
    }

    private int resolvePlayer(Scene scene, ScriptArgs event) {
        var members = scene.getPlayers();
        if (event != null && (event.getCallerUid() != 0 || event.type == EventType.EVENT_CLIENT_EXECUTE)) {
            // The session identifies the caller. The reported entities may belong to other players.
            for (var member : members) {
                if (member.getUid() == event.getCallerUid() && member.getScene() == scene)
                    return member.getUid();
            }
            return 0;
        }
        var from = player(scene, source);
        var to = player(scene, target);
        // There is no single caller for two different players. Never guess the host in co-op.
        if (from != null && to != null && from != to) return 0;
        var participant = to != null ? to : from;
        if (participant != null)
            return participant.getScene() == scene && members.contains(participant)
                    ? participant.getUid() : 0;
        // Leaving a region can remove the target before the queued event runs.
        if (target != 0 && event != null
                && (event.type == EventType.EVENT_ENTER_REGION
                        || event.type == EventType.EVENT_LEAVE_REGION)
                && !scene.getEntities().containsKey(target)) {
            // An avatar swap removes the old entity, but its owner may still be in the scene.
            for (var member : members) {
                if (member.getScene() != scene || member.getTeamManager() == null) continue;
                // A synchronized list still has a fail-fast iterator during a party edit.
                var roster = member.getTeamManager().getActiveTeam().toArray(EntityAvatar[]::new);
                for (var avatar : roster) {
                    if (avatar != null && avatar.getId() == target) return member.getUid();
                }
            }
            return 0;
        }
        var snapshot = members.toArray(Player[]::new);
        return snapshot.length == 1 && snapshot[0].getScene() == scene ? snapshot[0].getUid() : 0;
    }

    @Override
    public LuaValue get(LuaValue key) {
        return switch (key.tojstring()) {
            case "uid" -> valueOf(uid);
            case "owner_uid" -> valueOf(owner);
            case "group_id" -> valueOf(group);
            case "source_entity_id" -> valueOf(source);
            case "target_entity_id" -> valueOf(target);
            default -> receiver.get(key);
        };
    }
}
