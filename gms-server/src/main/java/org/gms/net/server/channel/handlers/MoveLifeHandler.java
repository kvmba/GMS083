/*
    This file is part of the OdinMS Maple Story Server
    Copyright (C) 2008 Patrick Huy <patrick.huy@frz.cc>
               Matthias Butz <matze@odinms.de>
               Jan Christian Meyer <vimes@odinms.de>

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as
    published by the Free Software Foundation version 3 as published by
    the Free Software Foundation. You may not use, modify or distribute
    this program under any other version of the GNU Affero General Public
    License.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/
package org.gms.net.server.channel.handlers;

import org.gms.client.Character;
import org.gms.client.Client;
import org.gms.config.GameConfig;
import org.gms.extension.event.MonsterAttackEvent;
import org.gms.extension.runtime.HostHooks;
import org.gms.net.packet.InPacket;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.gms.server.life.MobSkill;
import org.gms.server.life.MobSkillFactory;
import org.gms.server.life.MobSkillId;
import org.gms.server.life.MobSkillType;
import org.gms.server.life.Monster;
import org.gms.server.life.MonsterInformationProvider;
import org.gms.server.maps.MapObject;
import org.gms.server.maps.MapObjectType;
import org.gms.server.maps.MapleMap;
import org.gms.util.PacketCreator;
import org.gms.exception.EmptyMovementException;

import java.awt.*;
import java.util.LinkedList;
import java.util.List;

/**
 * @author Danny (Leifde)
 * @author ExtremeDevilz
 * @author Ronan (HeavenMS)
 */
public final class MoveLifeHandler extends AbstractMovementPacketHandler {
    private static final Logger log = LoggerFactory.getLogger(MoveLifeHandler.class);

    @Override
    public void handlePacket(InPacket p, Client c) {
        Character player = c.getPlayer();
        MapleMap map = player.getMap();

        if (player.isChangingMaps()) {  // thanks Lame for noticing mob movement shuffle (mob OID on different maps) happening on map transitions
            return;
        }

        int objectid = p.readInt();
        short moveid = p.readShort();
        MapObject mmo = map.getMapObject(objectid);
        if (mmo == null || mmo.getType() != MapObjectType.MONSTER) {
            return;
        }

        Monster monster = (Monster) mmo;
        Runnable afterMove;
        // A headless hit and a controller's in-flight move must not overwrite each other.
        monster.lockMonster();
        try {
            // Damage/removal may have completed while this packet was waiting for the lock.
            if (!monster.isAlive() || monster.getMap() != map || map.getMapObject(objectid) != monster) {
                return;
            }
            afterMove = handleMovement(p, c, player, map, monster, moveid);
        } finally {
            monster.unlockMonster();
        }
        // A listener can acquire map or character locks. Always release the monster first.
        if (afterMove != null) {
            afterMove.run();
        }
    }

    private Runnable handleMovement(InPacket p, Client c, Character player, MapleMap map,
                                    Monster monster, short moveid) {
        boolean hitReaction = monster.isHitReactionActive();
        int objectid = monster.getObjectId();
        List<Character> banishPlayers = null;

        byte pNibbles = p.readByte();
        byte rawActivity = p.readByte();
        int skillId = p.readByte() & 0xff;
        int skillLv = p.readByte() & 0xff;
        short pOption = p.readShort();
        p.skip(8);

        // The wire activity includes the facing bit, so each action spans two values.
        boolean isAttack = rawActivity >= 24 && rawActivity <= 41;
        boolean isSkill = rawActivity >= 42 && rawActivity <= 59;
        // Both canUseAttack and canUseSkill can spend MP before the movement acknowledgement.
        if (isAttack || isSkill) {
            Character controller = monster.getController();
            if (controller == null || controller.getId() != player.getId()) {
                return null;
            }
        }
        MobSkill cast = null;
        if (isSkill && monster.hasSkill(skillId, skillLv)) {
            MobSkillType type = MobSkillType.from(skillId).orElseThrow();
            MobSkill requested = MobSkillFactory.getMobSkillOrThrow(type, skillLv);
            if (monster.canUseSkill(requested, true)) {
                cast = requested;
            }
        }
        if (hitReaction) {
            // An in-flight cast has already started on the controller and consumes its cooldown.
            // The hit interrupts its effect; even an ACK would reactivate the controller too soon.
            return null;
        }

        int useSkillId = 0;
        int useSkillLevel = 0;
        if (cast != null) {
            useSkillId = skillId;
            useSkillLevel = skillLv;
            int animationTime = MonsterInformationProvider.getInstance().getMobSkillAnimationTime(cast);
            if (animationTime > 0 && cast.getType() != MobSkillType.BANISH) {
                cast.applyDelayedEffect(player, monster, true, animationTime);
            } else {
                banishPlayers = new LinkedList<>();
                cast.applyEffect(player, monster, true, banishPlayers);
            }
        } else if (!isAttack || monster.canUseAttack((rawActivity - 24) / 2, false) < 1) {
            // Keep the movement without replaying a rejected cast's animation and sound.
            rawActivity = -1;
            pOption = 0;
        }

        boolean nextMovementCouldBeSkill = !(isSkill || (pNibbles != 0));
        MobSkill nextUse = null;
        int nextSkillId = 0;
        int nextSkillLevel = 0;
        int mobMp = monster.getMp();
        if (nextMovementCouldBeSkill && monster.hasAnySkill()) {
            MobSkillId skillToUse = monster.getRandomSkill();
            nextSkillId = skillToUse.type().getId();
            nextSkillLevel = skillToUse.level();
            nextUse = MobSkillFactory.getMobSkillOrThrow(skillToUse.type(), skillToUse.level());

            if (!(nextUse != null && monster.canUseSkill(nextUse, false) && nextUse.getHP() >= (int) (((float) monster.getHp() / monster.getMaxHp()) * 100) && mobMp >= nextUse.getMpCon())) {
                // thanks OishiiKawaiiDesu for noticing mobs trying to cast skills they are not supposed to be able

                nextSkillId = 0;
                nextSkillLevel = 0;
                nextUse = null;
                nextMovementCouldBeSkill = false;   // 广播给其他玩家的"下一步可能放技能"标志与许可保持一致
            }
        }

        p.readByte();
        p.readInt(); // whatever
        short start_x = p.readShort(); // hmm.. startpos?
        short start_y = p.readShort(); // hmm...
        Point startPos = new Point(start_x, start_y - 2);
        Point serverStartPos = new Point(monster.getPosition());

        Boolean aggro = monster.aggroMoveLifeUpdate(player);
        if (aggro == null) {
            return null;
        }

        if (nextUse != null) {
            c.sendPacket(PacketCreator.moveMonsterResponse(objectid, moveid, mobMp, aggro, nextSkillId, nextSkillLevel));
        } else {
            c.sendPacket(PacketCreator.moveMonsterResponse(objectid, moveid, mobMp, aggro));
        }


        try {
            int movementDataStart = p.getPosition();
            updatePosition(p, monster, -2);  // Thanks Doodle & ZERO傑洛 for noticing sponge-based bosses moving out of stage in case of no-offset applied
            long movementDataLength = p.getPosition() - movementDataStart; //how many bytes were read by updatePosition
            p.seek(movementDataStart);

            if (GameConfig.getServerBoolean("use_debug_show_life_move")) {
                log.info("{} rawAct: {}, opt: {}, skillId: {}, skillLv: {}, allowSkill: {}, mobMp: {}",
                        isSkill ? "SKILL" : (isAttack ? "ATTCK" : ""), rawActivity, pOption, useSkillId,
                        useSkillLevel, nextMovementCouldBeSkill, mobMp);
            }

            map.broadcastMessage(player, PacketCreator.moveMonster(objectid, nextMovementCouldBeSkill,
                    rawActivity, useSkillId, useSkillLevel, pOption, startPos, p, movementDataLength), serverStartPos);
            //updatePosition(res, monster, -2); //does this need to be done after the packet is broadcast?
            map.moveMonster(monster, monster.getPosition());
            if (isAttack && rawActivity >= 24) {
                var attack = new MonsterAttackEvent(map, monster, (rawActivity - 24) / 2,
                        (rawActivity & 1) != 0, serverStartPos.x, serverStartPos.y);
                return () -> HostHooks.publish(attack);
            }
        } catch (EmptyMovementException e) {
        }

        if (banishPlayers == null || banishPlayers.isEmpty()) {
            return null;
        }
        List<Character> targets = banishPlayers;
        return () -> {
            for (Character chr : targets) {
                chr.changeMapBanish(monster.getBanish().getMap(), monster.getBanish().getPortal(), monster.getBanish().getMsg());
            }
        };
    }
}
