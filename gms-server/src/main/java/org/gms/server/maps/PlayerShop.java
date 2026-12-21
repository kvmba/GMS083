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
package org.gms.server.maps;

import org.gms.client.Character;
import org.gms.client.Client;
import org.gms.client.Stat;
import org.gms.client.inventory.Item;
import org.gms.client.inventory.manipulator.KarmaManipulator;
import org.gms.client.inventory.manipulator.MerchantDelivery;
import org.gms.net.packet.Packet;
import org.gms.server.Trade;
import org.gms.util.PacketCreator;
import org.gms.util.Pair;
import org.gms.extension.runtime.HostHooks;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * @author Matze
 * @author Ronan - concurrency protection
 */
public class PlayerShop extends AbstractMapObject {
    private final AtomicBoolean open = new AtomicBoolean(false);
    private final Character owner;
    private final int itemid;

    private final Character[] visitors = new Character[3];
    private final List<PlayerShopItem> items = new ArrayList<>();
    private final List<SoldItem> sold = new LinkedList<>();
    private String description;
    private int boughtnumber = 0;
    private final List<String> bannedList = new ArrayList<>();
    private final List<Pair<Character, String>> chatLog = new LinkedList<>();
    private final Map<Integer, Byte> chatSlot = new LinkedHashMap<>();
    private final Lock visitorLock = new ReentrantLock(true);

    public PlayerShop(Character owner, String description, int itemid) {
        this.setPosition(owner.getPosition());
        this.owner = owner;
        this.description = description;
        this.itemid = itemid;
    }

    public int getChannel() {
        return owner.getClient().getChannel();
    }

    public int getMapId() {
        return owner.getMapId();
    }

    public int getItemId() {
        return itemid;
    }

    public boolean isOpen() {
        return open.get();
    }

    public void setOpen(boolean openShop) {
        open.set(openShop);
    }

    public boolean hasFreeSlot() {
        visitorLock.lock();
        try {
            return visitors[0] == null || visitors[1] == null || visitors[2] == null;
        } finally {
            visitorLock.unlock();
        }
    }

    public byte[] getShopRoomInfo() {
        visitorLock.lock();
        try {
            byte count = 0;
            //if (this.isOpen()) {
            for (Character visitor : visitors) {
                if (visitor != null) {
                    count++;
                }
            }
            //} else {  shouldn't happen since there isn't a "closed" state for player shops.
            //    count = (byte) (visitors.length + 1);
            //}

            return new byte[]{count, (byte) visitors.length};
        } finally {
            visitorLock.unlock();
        }
    }

    public boolean isOwner(Character chr) {
        return owner.equals(chr);
    }

    private void addVisitor(Character visitor) {
        for (int i = 0; i < 3; i++) {
            if (visitors[i] == null) {
                visitors[i] = visitor;
                visitor.setSlot(i + 1);

                this.broadcast(PacketCreator.getPlayerShopNewVisitor(visitor, i + 1));
                owner.getMap().broadcastMessage(PacketCreator.updatePlayerShopBox(this));
                break;
            }
        }
    }

    public void forceRemoveVisitor(Character visitor) {
        if (visitor == owner) {
            owner.getMap().removeMapObject(this);
            owner.setPlayerShop(null);
        }

        visitorLock.lock();
        try {
            for (int i = 0; i < 3; i++) {
                if (visitors[i] != null && visitors[i].getId() == visitor.getId()) {
                    visitors[i].setPlayerShop(null);
                    visitors[i] = null;
                    visitor.setSlot(-1);

                    this.broadcast(PacketCreator.getPlayerShopRemoveVisitor(i + 1, PacketCreator.PLAYER_SHOP_LEAVE_USER_REQUEST));
                    owner.getMap().broadcastMessage(PacketCreator.updatePlayerShopBox(this));
                    return;
                }
            }
        } finally {
            visitorLock.unlock();
        }
    }

    public void removeVisitor(Character visitor) {
        if (visitor == owner) {
            owner.getMap().removeMapObject(this);
            owner.setPlayerShop(null);
        } else {
            visitorLock.lock();
            try {
                for (int i = 0; i < 3; i++) {
                    if (visitors[i] != null && visitors[i].getId() == visitor.getId()) {
                        visitor.setSlot(-1);    //absolutely cant remove player slot for late players without dc'ing them... heh

                        // Clear only the departing seat; the remaining guests KEEP their positions. Seats
                        // must stay stable: the client pins every guest to the position it read on entry
                        // (OnEnterResult), and the leave/close packets name a seat the receiver compares
                        // against its own position. Compacting the array here would silently renumber a
                        // remaining guest, so its client and the server would disagree on its seat - the
                        // mismatch closes windows with blank popups and can disconnect. HiredMerchant and
                        // the reference GMS095 server likewise leave a hole instead of renumbering.
                        visitors[i] = null;

                        owner.sendPacket(PacketCreator.getPlayerShopRemoveVisitor(i + 1, PacketCreator.PLAYER_SHOP_LEAVE_USER_REQUEST));

                        this.broadcastRestoreToVisitors(i + 1);
                        owner.getMap().broadcastMessage(PacketCreator.updatePlayerShopBox(this));
                        return;
                    }
                }
            } finally {
                visitorLock.unlock();
            }

            owner.getMap().broadcastMessage(PacketCreator.updatePlayerShopBox(this));
        }
    }

    public boolean isVisitor(Character visitor) {
        visitorLock.lock();
        try {
            return visitors[0] == visitor || visitors[1] == visitor || visitors[2] == visitor;
        } finally {
            visitorLock.unlock();
        }
    }

    public boolean addItem(PlayerShopItem item) {
        synchronized (items) {
            if (items.size() >= 16) {
                return false;
            }

            items.add(item);
            return true;
        }
    }

    public void takeItemBack(int slot, Character chr) {
        synchronized (items) {
            PlayerShopItem shopItem = items.get(slot);
            if (!shopItem.isExist() || shopItem.getBundles() <= 0) return;
            Item item = shopItem.copyBundles(shopItem.getBundles());
            short quantity = item.getQuantity();
            try (var delivery = new MerchantDelivery(chr.getClient())) {
                if (!delivery.prepare(List.of(item))) {
                    chr.sendPacket(PacketCreator.serverNotice(1, "请在你的背包中空出一个位置再取回物品。"));
                    chr.sendPacket(PacketCreator.enableActions());
                    return;
                }
                items.remove(slot);
                delivery.deliver();
                chr.sendPacket(PacketCreator.getShowItemGain(item.getItemId(), quantity));
                chr.sendPacket(PacketCreator.removeShopItem(items.size(), slot));
            }
        }
    }

    public boolean buy(Client c, int item, short quantity) {
        boolean purchased = sell(c.getPlayer(), item, quantity, null);
        if (!purchased) c.sendPacket(PacketCreator.enableActions());
        return purchased;
    }

    /** 机器人按选中时的商品身份成交，只结算店主，不向临时角色发货或扣款。 */
    public boolean botBuy(Character bot, PlayerShopItem shopItem, int itemPosition, short quantity) {
        return sell(bot, itemPosition, quantity, shopItem);
    }

    private boolean sell(Character buyer, int slot, short quantity, PlayerShopItem expected) {
        boolean bot = expected != null;
        // 进店/离店广播先持有访客锁、再读取货架，成交也遵循同一顺序。
        visitorLock.lock();
        try {
            if (!bot && !isVisitor(buyer)) return false;
            synchronized (items) {
                if (!isOpen() || quantity <= 0 || slot < 0 || slot >= items.size()) return false;
                PlayerShopItem listing = items.get(slot);
                if ((bot && listing != expected) || !listing.isExist() || listing.getBundles() < quantity) return false;
                if (listing.getItem().getQuantity() * quantity > Short.MAX_VALUE) {
                    if (!bot) buyer.dropMessage(1, "单次购买数量过大，请分多次购买。");
                    return false;
                }
                return settlePurchase(buyer, listing, slot, quantity, bot);
            }
        } finally {
            visitorLock.unlock();
        }
    }

    private boolean settlePurchase(Character buyer, PlayerShopItem listing, int slot, short quantity, boolean bot) {
        long total = (long) listing.getPrice() * quantity;
        if (total <= 0 || total > (bot ? Integer.MAX_VALUE : buyer.getMeso())) {
            if (!bot) buyer.dropMessage(1, "你没有足够的金币来购买此物品。");
            return false;
        }
        int proceeds = (int) total - Trade.getFee(total);
        synchronized (buyer) {
            try (var delivery = bot ? null : new MerchantDelivery(buyer.getClient())) {
                if (!bot) {
                    Item purchase = listing.copyBundles(quantity);
                    KarmaManipulator.toggleKarmaFlagToUntradeable(purchase);
                    if (!delivery.prepare(List.of(purchase))) {
                        buyer.dropMessage(1, "你的背包已满。请在购买此物品前空出一个位置。");
                        return false;
                    }
                }
                if (!buyer.payPlayerShop(owner, bot ? 0 : (int) total, proceeds)) {
                    if (!bot) buyer.dropMessage(1, "交易失败，请检查双方的金币余额。");
                    return false;
                }
                SoldItem sale = new SoldItem(buyer.getName(), listing.getItem().getItemId(), quantity, proceeds);
                synchronized (sold) {
                    sold.add(sale);
                }
                listing.setBundles((short) (listing.getBundles() - quantity));
                listing.setDoesExist(listing.getBundles() > 0);
                boolean soldOut = !listing.isExist() && ++boughtnumber == items.size();
                try {
                    if (!bot) {
                        delivery.deliver();
                        buyer.updateSingleStat(Stat.MESO, buyer.getMeso());
                    }
                    if (!HostHooks.isArtificial(owner)) {
                        owner.updateSingleStat(Stat.MESO, owner.getMeso());
                        owner.sendPacket(PacketCreator.getShowMesoGain(proceeds, false));
                        owner.sendPacket(PacketCreator.getPlayerShopOwnerUpdate(sale, slot));
                    }
                    if (!soldOut) broadcastStock();
                } finally {
                    if (soldOut) {
                        setOpen(false);
                        if (!HostHooks.isArtificial(owner)) owner.getWorldServer().unregisterPlayerShop(this);
                        closeShop();
                        if (!bot) owner.dropMessage(1, "你的商品已售罄，因此商店已关闭。");
                    }
                }
                return true;
            }
        }
    }

    public void broadcastToVisitors(Packet packet) {
        visitorLock.lock();
        try {
            for (int i = 0; i < 3; i++) {
                if (visitors[i] != null && !HostHooks.isArtificial(visitors[i])) {
                    visitors[i].sendPacket(packet);
                }
            }
        } finally {
            visitorLock.unlock();
        }
    }

    // Re-syncs the remaining visitors after a visitor left: signal the departure, then rebuild the
    // room so their seat/roster is correct again. The leave packet must name the DEPARTING seat,
    // not the receiver's own seat: the client (CPersonalShopDlg::OnLeave) closes the shop window
    // and pops a notice - with an empty message for an unmapped reason - only when the seat in the
    // packet equals its own position. Sending each visitor its own seat would therefore close the
    // browsing window of every remaining visitor with a blank popup.
    public void broadcastRestoreToVisitors(int leavingSeat) {
        visitorLock.lock();
        try {
            for (int i = 0; i < 3; i++) {
                if (visitors[i] != null) {
                    visitors[i].sendPacket(PacketCreator.getPlayerShopRemoveVisitor(leavingSeat, PacketCreator.PLAYER_SHOP_LEAVE_USER_REQUEST));
                }
            }

            for (int i = 0; i < 3; i++) {
                if (visitors[i] != null) {
                    visitors[i].sendPacket(PacketCreator.getPlayerShop(this, false));
                }
            }

            recoverChatLog();
        } finally {
            visitorLock.unlock();
        }
    }

    public void removeVisitors() {
        visitorLock.lock();
        try {
            Character[] leaving = visitors.clone();
            for (int i = 0; i < leaving.length; i++) {
                if (leaving[i] == null) continue;
                visitors[i] = null;
                leaving[i].setPlayerShop(null);
                leaving[i].setSlot(-1);
            }
            forceRemoveVisitor(owner);
            // 客户端只接受自身座位的离店通知，先完成所有解绑再发包。
            for (int i = 0; i < leaving.length; i++) {
                if (leaving[i] != null) {
                    MapleMap.sendBroadcastPacket(leaving[i],
                            PacketCreator.getPlayerShopRemoveVisitor(i + 1, PacketCreator.PLAYER_SHOP_LEAVE_HOST_OUT));
                }
            }
        } finally {
            visitorLock.unlock();
        }
    }

    public void broadcastStock() {
        visitorLock.lock();
        try {
            if (isOpen()) broadcast(PacketCreator.getPlayerShopItemUpdate(this));
        } finally {
            visitorLock.unlock();
        }
    }

    public void broadcast(Packet packet) {
        Client client = owner.getClient();
        if (client != null) {
            client.sendPacket(packet);
        }
        broadcastToVisitors(packet);
    }

    private byte getVisitorSlot(Character chr) {
        byte s = 0;
        for (Character mc : getVisitors()) {
            s++;
            if (mc != null) {
                if (mc.getName().equalsIgnoreCase(chr.getName())) {
                    break;
                }
            } else if (s == 3) {
                s = 0;
            }
        }

        return s;
    }

    public void chat(Client c, String chat) {
        chat(c.getPlayer(), chat);
    }

    public void chat(Character player, String chat) {
        byte s = getVisitorSlot(player);
        synchronized (chatLog) {
            chatLog.add(new Pair<>(player, chat));
            if (chatLog.size() > 25) {
                chatLog.remove(0);
            }
            chatSlot.put(player.getId(), s);
        }

        broadcast(PacketCreator.getPlayerShopChat(player, chat, s));
    }

    private void recoverChatLog() {
        synchronized (chatLog) {
            for (Pair<Character, String> it : chatLog) {
                Character chr = it.getLeft();
                Byte pos = chatSlot.get(chr.getId());

                broadcastToVisitors(PacketCreator.getPlayerShopChat(chr, it.getRight(), pos));
            }
        }
    }

    private void clearChatLog() {
        synchronized (chatLog) {
            chatLog.clear();
        }
    }

    public void closeShop() {
        clearChatLog();
        removeVisitors();
        owner.getMap().broadcastMessage(PacketCreator.removePlayerShopBox(this));
    }

    public void sendShop(Client c) {
        visitorLock.lock();
        try {
            c.sendPacket(PacketCreator.getPlayerShop(this, isOwner(c.getPlayer())));
        } finally {
            visitorLock.unlock();
        }
    }

    public Character getOwner() {
        return owner;
    }

    public Character[] getVisitors() {
        visitorLock.lock();
        try {
            Character[] copy = new Character[3];
            for (int i = 0; i < visitors.length; i++) {
                copy[i] = visitors[i];
            }

            return copy;
        } finally {
            visitorLock.unlock();
        }
    }

    public List<PlayerShopItem> getItems() {
        synchronized (items) {
            return Collections.unmodifiableList(items);
        }
    }

    public void setItems(List<PlayerShopItem> premadeShop) {
        synchronized (items) {
            items.addAll(premadeShop);
        }
    }

    public boolean hasItem(int itemid) {
        for (PlayerShopItem mpsi : getItems()) {
            if (mpsi.getItem().getItemId() == itemid && mpsi.isExist() && mpsi.getBundles() > 0) {
                return true;
            }
        }

        return false;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public void banPlayer(String name) {
        if (!bannedList.contains(name)) {
            bannedList.add(name);
        }

        Character target = null;
        int targetSeat = 0;
        visitorLock.lock();
        try {
            for (int i = 0; i < 3; i++) {
                if (visitors[i] != null && visitors[i].getName().equals(name)) {
                    target = visitors[i];
                    targetSeat = i + 1;
                    break;
                }
            }
        } finally {
            visitorLock.unlock();
        }

        if (target != null) {
            // The banned guest is addressed on its OWN seat with the "banned" reason; the client pops
            // the notice only when the seat matches its position (see getPlayerShopRemoveVisitor).
            target.sendPacket(PacketCreator.getPlayerShopRemoveVisitor(targetSeat, PacketCreator.PLAYER_SHOP_LEAVE_BANNED));
            removeVisitor(target);
        }
    }

    public boolean isBanned(String name) {
        return bannedList.contains(name);
    }

    public synchronized boolean visitShop(Character chr) {
        if (this.isBanned(chr.getName())) {
            chr.dropMessage(1, "你已被这家商店禁止进入。");
            return false;
        }

        visitorLock.lock();
        try {
            if (!open.get()) {
                chr.dropMessage(1, "这家商店还没有开门。");
                return false;
            }

            if (this.hasFreeSlot() && !this.isVisitor(chr)) {
                this.addVisitor(chr);
                chr.setPlayerShop(this);
                if (!HostHooks.isArtificial(chr)) {
                    this.sendShop(chr.getClient());
                }

                return true;
            }

            return false;
        } finally {
            visitorLock.unlock();
        }
    }

    public List<PlayerShopItem> sendAvailableBundles(int itemid) {
        List<PlayerShopItem> list = new LinkedList<>();
        List<PlayerShopItem> all = new ArrayList<>();

        synchronized (items) {
            all.addAll(items);
        }

        for (PlayerShopItem mpsi : all) {
            if (mpsi.getItem().getItemId() == itemid && mpsi.getBundles() > 0 && mpsi.isExist()) {
                list.add(mpsi);
            }
        }
        return list;
    }

    public List<SoldItem> getSold() {
        synchronized (sold) {
            return Collections.unmodifiableList(sold);
        }
    }

    @Override
    public void sendDestroyData(Client client) {
        client.sendPacket(PacketCreator.removePlayerShopBox(this));
    }

    @Override
    public void sendSpawnData(Client client) {
        client.sendPacket(PacketCreator.updatePlayerShopBox(this));
    }

    @Override
    public MapObjectType getType() {
        return MapObjectType.SHOP;
    }

    public class SoldItem {

        int itemid, mesos;
        short quantity;
        String buyer;

        public SoldItem(String buyer, int itemid, short quantity, int mesos) {
            this.buyer = buyer;
            this.itemid = itemid;
            this.quantity = quantity;
            this.mesos = mesos;
        }

        public String getBuyer() {
            return buyer;
        }

        public int getItemId() {
            return itemid;
        }

        public short getQuantity() {
            return quantity;
        }

        public int getMesos() {
            return mesos;
        }
    }
}
