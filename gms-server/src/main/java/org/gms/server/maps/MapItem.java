/*
	This file is part of the OdinMS Maple Story Server
    Copyright (C) 2008 ~ 2010 Patrick Huy <patrick.huy@frz.cc>
                       Matthias Butz <matze@odinms.de>
                       Jan Christian Meyer <vimes@odinms.de>

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License version 3
    as published by the Free Software Foundation. You may not use, modify
    or distribute this program under any other version of the
    GNU Affero General Public License.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/
package org.gms.server.maps;

import org.gms.client.Character;
import org.gms.client.Client;
import org.gms.client.inventory.Item;
import org.gms.util.PacketCreator;

import java.awt.*;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import static java.util.concurrent.TimeUnit.SECONDS;

public class MapItem extends AbstractMapObject {
    protected Client ownerClient;
    protected Item item;
    protected MapObject dropper;
    protected int character_ownerid, party_ownerid, meso, questid = -1;
    protected byte type;
    protected boolean pickedUp = false, playerDrop, partyDrop, permanentOwner;
    protected long dropTime;
    private final Lock itemLock = new ReentrantLock();

    public MapItem(Item item, Point position, MapObject dropper, Character owner, Client ownerClient, byte type, boolean playerDrop) {
        setPosition(position);
        this.item = item;
        this.dropper = dropper;
        this.character_ownerid = owner.getId();
        this.party_ownerid = owner.getPartyId();
        this.partyDrop = this.party_ownerid != -1;
        this.ownerClient = owner.getClient();
        this.meso = 0;
        this.type = type;
        this.playerDrop = playerDrop;
    }

    public MapItem(Item item, Point position, MapObject dropper, Character owner, Client ownerClient, byte type, boolean playerDrop, int questid) {
        setPosition(position);
        this.item = item;
        this.dropper = dropper;
        this.character_ownerid = owner.getId();
        this.party_ownerid = owner.getPartyId();
        this.partyDrop = this.party_ownerid != -1;
        this.ownerClient = owner.getClient();
        this.meso = 0;
        this.type = type;
        this.playerDrop = playerDrop;
        this.questid = questid;
    }

    public MapItem(int meso, Point position, MapObject dropper, Character owner, Client ownerClient, byte type, boolean playerDrop) {
        setPosition(position);
        this.item = null;
        this.dropper = dropper;
        this.character_ownerid = owner.getId();
        this.party_ownerid = owner.getPartyId();
        this.partyDrop = this.party_ownerid != -1;
        this.ownerClient = owner.getClient();
        this.meso = meso;
        this.type = type;
        this.playerDrop = playerDrop;
    }

    public final Item getItem() {
        return item;
    }

    public final int getQuest() {
        return questid;
    }

    public final int getItemId() {
        if (meso > 0) {
            return meso;
        }
        return item.getItemId();
    }

    public final MapObject getDropper() {
        return dropper;
    }

    public final int getOwnerId() {
        return character_ownerid;
    }

    /**
     * 与 {@link #getOwnerId()} 语义相同,但要求调用方已持有 {@link #itemLock}。
     * {@code character_ownerid} 在构造后即不可变,保留该锁定读是为了与
     * {@link #getPartyOwnerIdLocked()} 在遍历/扫描代码里保持一致的锁纪律。
     */
    public final int getOwnerIdLocked() {
        return character_ownerid;
    }

    /**
     * {@code party_ownerid} 是运行时可变字段,调用方必须持有 {@link #itemLock}
     * 再读取,否则与持锁写路径({@link #setPartyOwnerIdLocked(int)}、
     * {@link #canBePickedBy(Character)})并发时可能读到撕裂值。
     */
    public final int getPartyOwnerId() {
        return party_ownerid;
    }

    /**
     * 与 {@link #getPartyOwnerId()} 语义相同,但要求调用方已持有 {@link #itemLock}。
     */
    public final int getPartyOwnerIdLocked() {
        return party_ownerid;
    }

    /**
     * 与 {@link #setPartyOwnerId(int)} 语义相同,但要求调用方已持有 {@link #itemLock}。
     */
    public final void setPartyOwnerId(int partyid) {
        party_ownerid = partyid;
    }

    /**
     * 与 {@link #setPartyOwnerId(int)} 语义相同,但要求调用方已持有 {@link #itemLock}。
     * 配合 {@link #getOwnerIdLocked()}/{@link #getPartyOwnerIdLocked()} 在持锁
     * 路径上完成 owner 字段的读+写,避免锁外读写撕裂。
     */
    public final void setPartyOwnerIdLocked(int partyid) {
        party_ownerid = partyid;
    }

    public final int getClientsideOwnerId() {   // thanks nozphex (RedHat) for noting an issue with collecting party items
        if (this.party_ownerid == -1) {
            return this.character_ownerid;
        } else {
            return this.party_ownerid;
        }
    }

    public final boolean hasClientsideOwnership(Character player) {
        return character_ownerid == player.getId() || (!isOwnerOnlyMeso() && party_ownerid == player.getPartyId())
                || (!permanentOwner && hasExpiredOwnershipTime());
    }

    public final boolean isFFADrop() {
        return !permanentOwner && (type == 2 || type == 3 || hasExpiredOwnershipTime());
    }

    public final boolean hasExpiredOwnershipTime() {
        return System.currentTimeMillis() - dropTime >= SECONDS.toMillis(15);
    }

    /**
     * 判断 {@code chr} 是否可以拾取本掉落物。
     *
     * <p><b>并发约束:</b>本方法会在内部读取并可能改写 {@code character_ownerid} /
     * {@code party_ownerid} 实例字段,调用方必须已持有 {@link #itemLock}
     * (即先 {@code mdrop.lockItem()},再调用本方法),否则与其他持锁的
     * 读/写路径(例如 {@code MapleMap.updatePlayerItemDropsToParty})并发时
     * 会出现字段撕裂。所有调用方已调整为先加锁再调用。
     */
    public final boolean canBePickedBy(Character chr) {
        if (isOwnerOnlyMeso()) {
            return character_ownerid == chr.getId();
        }
        if (character_ownerid <= 0 || isFFADrop()) {
            return true;
        }

        if (party_ownerid == -1) {
            if (chr.getId() == character_ownerid) {
                return true;
            } else if (chr.isPartyMember(character_ownerid)) {
                party_ownerid = chr.getPartyId();
                return true;
            }
        } else {
            if (chr.getPartyId() == party_ownerid) {
                return true;
            } else if (chr.getId() == character_ownerid) {
                party_ownerid = chr.getPartyId();
                return true;
            }
        }

        return !permanentOwner && hasExpiredOwnershipTime();
    }

    /**
     * 标记本掉落物为"永久归属"。置位后 {@link #hasClientsideOwnership} /
     * {@link #isFFADrop} / {@link #canBePickedBy} 不再因归属超时而放开拾取，
     * 金币仅限本人拾取，物品仍可由队友拾取。
     *
     * <p><b>并发约束:</b>与 {@link #setPartyOwnerIdLocked(int)} 相同 ——
     * {@code permanentOwner} 被上述几个方法读取,调用方必须已持有
     * {@link #itemLock},否则与持锁路径并发时会出现字段撕裂。
     *
     * @deprecated 方法名未体现持锁约定,请改用 {@link #setPermanentOwnerLocked(boolean)}。
     *             保留仅为兼容既有插件(solomapling-plugin 的 DropCommands)。
     */
    @Deprecated
    public void setPermanentOwner(boolean permanentOwner) {
        this.permanentOwner = permanentOwner;
    }

    /**
     * 同 {@link #setPermanentOwner(boolean)},方法名显式体现"调用方须已持有
     * {@link #itemLock}"的约定,与 {@link #setPartyOwnerIdLocked(int)} 一致。
     *
     * <p><b>并发约束:</b>{@code permanentOwner} 被 {@link #hasClientsideOwnership} /
     * {@link #isFFADrop} / {@link #canBePickedBy} 读取,这些方法的调用方均需
     * 持锁,因此写入也必须在锁内,否则会出现字段撕裂。
     */
    public void setPermanentOwnerLocked(boolean permanentOwner) {
        this.permanentOwner = permanentOwner;
    }

    public final boolean isPermanentOwner() {
        return permanentOwner;
    }

    /** Call while holding the item lock. A designated meso payment never belongs to a party. */
    public final boolean isOwnerOnlyMeso() {
        return meso > 0 && permanentOwner;
    }

    public final Client getOwnerClient() {
        return (ownerClient.isLoggedIn() && !ownerClient.getPlayer().isAwayFromWorld()) ? ownerClient : null;
    }

    public final int getMeso() {
        return meso;
    }

    public final boolean isPlayerDrop() {
        return playerDrop;
    }

    public final boolean isPickedUp() {
        return pickedUp;
    }

    public void setPickedUp(final boolean pickedUp) {
        this.pickedUp = pickedUp;
    }

    public long getDropTime() {
        return dropTime;
    }

    public void setDropTime(long time) {
        this.dropTime = time;
    }

    public byte getDropType() {
        return type;
    }

    public void lockItem() {
        itemLock.lock();
    }

    public void unlockItem() {
        itemLock.unlock();
    }

    @Override
    public final MapObjectType getType() {
        return MapObjectType.ITEM;
    }

    @Override
    public void sendSpawnData(final Client client) {
        Character chr = client.getPlayer();

        if (chr.needQuestItem(questid, getItemId())) {
            this.lockItem();
            try {
                client.sendPacket(PacketCreator.dropItemFromMapObject(chr, this, null, getPosition(), (byte) 2));
            } finally {
                this.unlockItem();
            }
        }
    }

    @Override
    public void sendDestroyData(final Client client) {
        client.sendPacket(PacketCreator.removeItemFromMap(getObjectId(), 1, 0));
    }
}
