package emu.grasscutter.server.packet.recv;

import emu.grasscutter.game.expedition.*;
import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.game.inventory.InventoryAddResult.Status;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.AvatarExpeditionGetRewardReqOuterClass.AvatarExpeditionGetRewardReq;
import emu.grasscutter.net.proto.PacketHeadOuterClass.PacketHead;
import emu.grasscutter.net.proto.AvatarExpeditionRewardInfo._AvatarExpeditionRewardInfo;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.*;
import java.util.*;

@Opcodes(PacketOpcodes.AvatarExpeditionGetRewardReq)
public class HandlerAvatarExpeditionGetRewardReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        AvatarExpeditionGetRewardReq req = AvatarExpeditionGetRewardReq.parseFrom(payload);
        var player = session.getPlayer();

        int clientSeq = 0;
        try {
            if (header != null && header.length > 0) {
                clientSeq = PacketHead.parseFrom(header).getClientSequenceId();
            }
        } catch (Exception ignored) {
        }

        synchronized (player) {
            claim(session, req, clientSeq);
        }
    }

    private void claim(GameSession session, AvatarExpeditionGetRewardReq req, int clientSeq) {
        var player = session.getPlayer();
        boolean changed = ExpeditionHelper.refreshFinishedStates(player);

        List<GameItem> allItems = new ArrayList<>();
        List<_AvatarExpeditionRewardInfo> rewardInfos = new ArrayList<>();

        List<Long> claimedGuids = new ArrayList<>();
        for (var entry : player.getExpeditionInfo().entrySet()) {
            long guid = entry.getKey();
            ExpeditionInfo expInfo = entry.getValue();
            if (expInfo.getState() != 2 || (!req.getIsClaimAll() && guid != req.getAvatarGuid())) {
                continue;
            }

            var rewards = ExpeditionHelper.rollRewards(player, expInfo);
            if (rewards.isEmpty()) {
                continue;
            }
            var items = rewards.get();
            allItems.addAll(items);
            rewardInfos.add(PacketAvatarExpeditionGetRewardRsp.toRewardInfo(guid, expInfo, items));
            claimedGuids.add(guid);
        }

        int retcode = Retcode.RET_AVATAR_EXPEDITION_NO_AVATAR_CAN_TAKE_REWARD_VALUE;
        if (!claimedGuids.isEmpty()) {
            retcode = Retcode.RET_SUCC_VALUE;
            if (!allItems.isEmpty()) {
                var delivery = player.getInventory().addItems(allItems, ActionReason.ExpeditionReward);
                if (!delivery.allAccepted()) {
                    boolean full = delivery.entries().stream().anyMatch(
                            entry -> entry.status() == Status.CAPACITY_FULL || entry.status() == Status.STACK_LIMIT);
                    retcode = full ? Retcode.RET_ITEM_EXCEED_LIMIT_VALUE : Retcode.RET_FAIL_VALUE;
                }
            }
            if (retcode == Retcode.RET_SUCC_VALUE) {
                claimedGuids.forEach(player::removeExpeditionInfo);
                changed = true;
            } else {
                rewardInfos.clear();
            }
        }

        if (changed) {
            player.save();
        }
        var rsp = new PacketAvatarExpeditionGetRewardRsp(player.getExpeditionInfo(), rewardInfos, retcode);
        if (clientSeq > 0) {
            rsp.buildHeader(clientSeq);
        }
        session.send(rsp);
        session.send(new PacketAvatarExpeditionDataNotify(player.getExpeditionInfo()));
        session.send(
                new PacketAvatarExpeditionAllDataRsp(
                        player.getExpeditionInfo(), player.getExpeditionLimit()));
    }
}
