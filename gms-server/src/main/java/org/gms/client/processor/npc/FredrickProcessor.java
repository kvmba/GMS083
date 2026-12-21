/*
	This file is part of the OdinMS Maple Story Server
    Copyright (C) 2008 Patrick Huy <patrick.huy@frz.cc>
		       Matthias Butz <matze@odinms.de>
		       Jan Christian Meyer <vimes@odinms.de>

    Copyleft (L) 2016 - 2019 RonanLana (HeavenMS)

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
package org.gms.client.processor.npc;

import org.gms.client.Character;
import org.gms.client.Client;
import org.gms.client.Stat;
import org.gms.client.inventory.Item;
import org.gms.client.inventory.MerchantStorage;
import org.gms.client.inventory.manipulator.MerchantDelivery;
import org.gms.net.server.Server;
import org.gms.net.server.world.World;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.gms.server.maps.HiredMerchant;
import org.gms.service.NoteService;
import org.gms.util.DatabaseConnection;
import org.gms.util.I18nUtil;
import org.gms.util.PacketCreator;
import org.gms.util.Pair;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

import static java.util.concurrent.TimeUnit.DAYS;

/**
 * @author RonanLana - synchronization of Fredrick modules and operation results
 */
public class FredrickProcessor {
    private static final Logger log = LoggerFactory.getLogger(FredrickProcessor.class);
    private static final int[] dailyReminders = new int[]{2, 5, 10, 15, 30, 60, 90, Integer.MAX_VALUE};

    private final NoteService noteService;

    public FredrickProcessor(NoteService noteService) {
        this.noteService = noteService;
    }

    /**
     * 计算从 then 到 timeNow 经过的天数。
     * <p>
     * then 为 null 时（例如 lastLogoutTime 从未写入的老数据）返回 0，即按"尚未经过时间"处理：
     * 宁可少发一次提醒、不清理，也不要因为一条脏数据把玩家寄存在弗兰德里处的物品判为过期。
     */
    public static int timestampElapsedDays(Timestamp then, long timeNow) {
        if (then == null) {
            return 0;
        }

        return (int) ((timeNow - then.getTime()) / DAYS.toMillis(1));
    }

    private static String fredrickReminderMessage(int daynotes) {
        String msg;

        if (daynotes < 4) {
            msg = I18nUtil.getMessage("FredrickProcessor.fredrickReminderMessage.message1", dailyReminders[daynotes]);
        } else {
            msg = I18nUtil.getMessage("FredrickProcessor.fredrickReminderMessage.message2", dailyReminders[daynotes]);
        }

        return msg;
    }

    private static void removeFredrickReminders(List<String> names) throws SQLException {
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("DELETE FROM `notes` WHERE `from` = 'FREDRICK' AND `to` = ?")) {
            for (String name : names) {
                ps.setString(1, name);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private record Expired(int cid, int world, String name) {}

    public void runFredrickSchedule() {
        try {
            List<Expired> expiredCids = new ArrayList<>();
            List<Pair<Pair<Integer, String>, Integer>> notifCids = new LinkedList<>();
            try (Connection con = DatabaseConnection.getConnection();
                 PreparedStatement ps = con.prepareStatement("SELECT * FROM fredstorage f LEFT JOIN (SELECT id, name, world, lastLogoutTime FROM characters) AS c ON c.id = f.cid");
                 ResultSet rs = ps.executeQuery()) {
                long curTime = System.currentTimeMillis();

                while (rs.next()) {
                    int cid = rs.getInt("cid");
                    int world = rs.getInt("world");
                    Timestamp ts = rs.getTimestamp("timestamp");
                    int daynotes = Math.min(dailyReminders.length - 1, rs.getInt("daynotes"));

                    // LEFT JOIN 未命中说明 fredstorage 里是一条孤儿行：对应的角色已经不存在了
                    // （例如早期版本删角色时没连带清理 fredstorage）。此时 name 为 null，
                    // 直接当作过期清理掉，顺便把残留的雇佣商店物品和金币记录一并回收。
                    String name = rs.getString("name");
                    if (name == null) {
                        expiredCids.add(new Expired(cid, world, null));
                        continue;
                    }

                    int elapsedDays = timestampElapsedDays(ts, curTime);
                    if (elapsedDays > 100) {
                        expiredCids.add(new Expired(cid, world, name));
                    } else {
                        int notifDay = dailyReminders[daynotes];

                        if (elapsedDays >= notifDay) {
                            do {
                                daynotes++;
                                notifDay = dailyReminders[daynotes];
                            } while (elapsedDays >= notifDay);

                            Timestamp logoutTs = rs.getTimestamp("lastLogoutTime");
                            // lastLogoutTime 为 NULL 时 timestampElapsedDays 返回 0（视为刚刚活跃），
                            // 因此永远不会命中 inactivityDays >= 7 的静默分支，提醒照常发出。
                            int inactivityDays = timestampElapsedDays(logoutTs, curTime);

                            if (inactivityDays < 7 || daynotes >= dailyReminders.length - 1) {  // don't spam inactive players
                                notifCids.add(new Pair<>(new Pair<>(cid, name), daynotes));
                            }
                        }
                    }
                }

            }

            if (!expiredCids.isEmpty()) {
                List<String> names = new ArrayList<>(expiredCids.size());
                for (Expired entry : expiredCids) {
                    try (var storage = new MerchantStorage()) {
                        if (!storage.expire(entry.cid)) continue;
                        storage.commit();
                    }
                    if (entry.name == null) continue;
                    names.add(entry.name);
                    World world = Server.getInstance().getWorld(entry.world);
                    Character chr = world == null ? null : world.getPlayerStorage().getCharacterById(entry.cid);
                    if (chr != null) chr.syncMerchantMeso(0);
                }
                if (!names.isEmpty()) removeFredrickReminders(names);
            }

            if (!notifCids.isEmpty()) {
                try (Connection con = DatabaseConnection.getConnection();
                     PreparedStatement ps = con.prepareStatement("UPDATE `fredstorage` SET `daynotes` = ? WHERE `cid` = ?")) {
                    for (Pair<Pair<Integer, String>, Integer> cid : notifCids) {
                        ps.setInt(1, cid.getRight());
                        ps.setInt(2, cid.getLeft().getLeft());
                        ps.addBatch();

                        String msg = fredrickReminderMessage(cid.getRight() - 1);
                        noteService.sendNormal(msg, "FREDRICK", cid.getLeft().getRight());
                    }

                    ps.executeBatch();
                }
            }
        } catch (SQLException e) {
            log.error("Failed to process Fredrick reminders and expired items", e);
        }
    }

    private static byte retrieve(Client client, Character chr) throws SQLException {
        int owner = chr.getId();
        try (var storage = MerchantStorage.forCharacter(chr); var delivery = new MerchantDelivery(client)) {
            int balance = storage.netBalance(owner);
            var stored = storage.loadItems(owner);
            List<Item> items = new ArrayList<>(stored.size());
            for (var entry : stored) items.add(entry.getLeft());
            List<Item> deferred = new ArrayList<>();
            if (!delivery.prepare(items, deferred)) return 0x22;
            if (delivery.isEmpty() && !deferred.isEmpty() && balance == 0) return 0x20;
            storage.finishClaim(owner, deferred);
            delivery.persist(storage);
            if (!chr.settleMerchantMeso(balance, storage)) {
                return (byte) (balance > 0 ? 0x1F : 0x21);
            }
            chr.syncMerchantMeso(0);
            delivery.deliver();
            if (balance != 0) chr.updateSingleStat(Stat.MESO, chr.getMeso());
            if (!deferred.isEmpty()) chr.message("限持一件的物品仍在寄存中，请处理背包中的同种物品后再领取。");
            return 0x1E;
        }
    }

    public void fredrickRetrieveItems(Client c) {     // thanks Gustav for pointing out the dupe on Fredrick handling
        if (c.tryacquireClient()) {
            try {
                Character chr = c.getPlayer();

                // 营业或设置期间，type=6 记录属于货架，不能同时从弗雷德里克领取。
                HiredMerchant active = c.getWorldServer().getHiredMerchant(chr.getId());
                if (chr.hasMerchant() || (active != null && active.isOwner(chr))) {
                    chr.dropMessage(1, "取回存放物品前，请先关闭你的雇佣商店。");
                    chr.sendPacket(PacketCreator.enableActions());
                    return;
                }

                try {
                    synchronized (chr) {
                        chr.sendPacket(PacketCreator.fredrickMessage(retrieve(c, chr)));
                    }
                } catch (SQLException ex) {
                    log.error("Failed to retrieve merchant storage for {}", chr.getId(), ex);
                    chr.message("发生了未知错误。");
                    chr.sendPacket(PacketCreator.enableActions());
                }
            } finally {
                c.releaseClient();
            }
        }
    }
}
