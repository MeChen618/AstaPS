package emu.grasscutter.scripts;

import emu.grasscutter.game.entity.*;
import emu.grasscutter.game.world.Scene;
import emu.grasscutter.game.world.SceneGroupInstance;
import emu.grasscutter.net.proto.VisionTypeOuterClass.VisionType;
import emu.grasscutter.scripts.data.*;
import emu.grasscutter.server.packet.send.PacketGroupSuiteNotify;
import java.util.*;
import java.util.function.Consumer;

/** Lua operations on the stages of one loaded group. The selected stage survives a reload. */
final class FlowSuiteController {
    enum Operation { GO, SELECT, ADD, REMOVE, KILL }

    private FlowSuiteController() {}

    static boolean apply(SceneScriptManager scripts, int groupId, int index, int policy,
            Operation operation, Consumer<SceneGroupInstance> persist) {
        if (groupId <= 0 || index <= 0 || policy < 0 || policy > 1 || scripts.isDestroyed())
            return false;
        // getGroupById can load a whole scene block even for a rejected request.
        var instance = scripts.getGroupInstanceById(groupId);
        var group = instance == null ? null : instance.getLuaGroup();
        if (group == null || group.id != groupId || !group.isFlow()) return false;
        var suite = group.getSuiteByIndex(index);
        if (suite == null) return false;

        var scene = scripts.getScene();
        List<GameEntity> deaths = List.of();
        synchronized (scene) {
            if (scripts.isDestroyed() || scripts.getGroupInstanceById(groupId) != instance
                    || instance.getLuaGroup() != group) return false;
            switch (operation) {
                // Flow-only stages never use ordinary ban_refresh. Reuse the persisted
                // pending target so older builds can round-trip a deferred selection.
                case SELECT -> instance.setTargetSuiteId(
                        index == instance.getActiveSuiteId() ? 0 : index);
                case GO -> {
                    if (instance.getActiveSuiteId() == index) return false;
                    reconcile(scripts, instance, index, suite, null, false);
                    scene.broadcastPacket(new PacketGroupSuiteNotify(groupId, index));
                }
                case ADD -> {
                    prepareMembers(instance, suite);
                    add(scripts, instance, suite, policy == 1, null);
                }
                case REMOVE, KILL -> {
                    scripts.deregisterTrigger(suite.sceneTriggers);
                    suite.sceneRegions.forEach(scripts::deregisterRegion);
                    var remove = scene.getEntities().values().stream()
                            .filter(e -> e.getGroupId() == groupId)
                            .filter(e -> matches(suite, e, policy == 1))
                            .toList();
                    if (operation == Operation.KILL) {
                        deaths = remove.stream().filter(e -> !(e instanceof EntityNPC)).toList();
                        remove = remove.stream().filter(e -> e instanceof EntityNPC).toList();
                    }
                    scene.removeEntities(remove, VisionType.VisionType_VISION_MISS);
                }
            }
        }
        // onDeath may wait for a Lua action which in turn needs the scene monitor.
        for (var entity : deaths) {
            if (scripts.isDestroyed() || scripts.getGroupInstanceById(groupId) != instance) break;
            if (scene.getEntities().get(entity.getId()) == entity) scene.killEntity(entity);
        }
        persist.accept(instance);
        return true;
    }

    /** Reconcile all live members, including those added by extra suites. */
    static void reconcile(SceneScriptManager scripts, SceneGroupInstance instance, int index,
            SceneSuite suite, List<GameEntity> entitiesAdded, boolean resetMonsters) {
        var scene = scripts.getScene();
        var group = instance.getLuaGroup();
        synchronized (scene) {
            scripts.retainFlowBindings(group, suite);
            var obsolete = scene.getEntities().values().stream()
                    .filter(e -> e.getGroupId() == group.id)
                    // Explicit resets respawn even shared monsters at full health. A Lua
                    // GoToFlowSuite transition keeps live members that belong to both stages.
                    .filter(e -> obsolete(group, suite, e)
                            || (resetMonsters && e instanceof EntityMonster
                                    && suite.monsters.contains(e.getConfigId())))
                    .toList();
            scene.removeEntities(obsolete, VisionType.VisionType_VISION_MISS);
            select(instance, index, suite);
            add(scripts, instance, suite, true, entitiesAdded);
        }
    }

    private static boolean obsolete(SceneGroup group, SceneSuite next, GameEntity entity) {
        int id = entity.getConfigId();
        return entity instanceof EntityMonster && group.monsters.containsKey(id) && !next.monsters.contains(id)
                || entity instanceof EntityGadget && group.gadgets.containsKey(id) && !next.gadgets.contains(id)
                || entity instanceof EntityNPC && group.npcs.containsKey(id) && !next.flowNpcIds.contains(id);
    }

    private static boolean matches(SceneSuite suite, GameEntity entity, boolean complete) {
        int id = entity.getConfigId();
        return entity instanceof EntityMonster && suite.monsters.contains(id)
                || entity instanceof EntityNPC && suite.flowNpcIds.contains(id)
                || entity instanceof EntityGadget gadget && suite.gadgets.contains(id)
                        && (!complete || gadget.getState() == suite.flowGadgetStates.get(id));
    }

    private static void select(SceneGroupInstance instance, int index, SceneSuite suite) {
        prepareMembers(instance, suite);
        instance.ensureCachedVariables();
        instance.getCachedVariables().putAll(suite.flowVariables);
        instance.getCachedGadgetStates().putAll(suite.flowGadgetStates);
        instance.setActiveSuiteId(index);
        instance.setTargetSuiteId(0);
    }

    private static void prepareMembers(SceneGroupInstance instance, SceneSuite suite) {
        // A new stage may reuse the same monster configs. Never clear permanent gadget records.
        instance.getDeadEntities().removeAll(suite.monsters);
    }

    private static void add(SceneScriptManager scripts, SceneGroupInstance instance,
            SceneSuite suite, boolean complete, List<GameEntity> entitiesAdded) {
        var scene = scripts.getScene();
        var group = instance.getLuaGroup();
        for (var config : suite.sceneGadgets) {
            var existing = scene.getEntityByConfigId(config.config_id, group.id);
            int state = complete ? suite.flowGadgetStates.get(config.config_id) : config.state;
            if (existing == null || complete) {
                instance.getCachedGadgetStates().put(config.config_id, state);
                if (existing instanceof EntityGadget gadget) gadget.updateState(state);
            }
        }
        scripts.addGroupSuite(instance, suite, entitiesAdded);
    }
}
