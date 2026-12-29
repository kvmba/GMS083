/*
 This file is part of the OdinMS Maple Story Server
 Copyright (C) 2008 Patrick Huy <patrick.huy@frz.cc>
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
package org.gms.client.inventory;

import org.gms.util.DatabaseConnection;
import org.gms.server.ItemInformationProvider;
import org.gms.util.Pair;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * @author Flav
 */
public enum ItemFactory {

    INVENTORY(1, false),
    STORAGE(2, true),
    CASH_EXPLORER(3, true),
    CASH_CYGNUS(4, true),
    CASH_ARAN(5, true),
    MERCHANT(6, false),
    CASH_OVERALL(7, true),
    MARRIAGE_GIFTS(8, false),
    DUEY(9, false);
    private final int value;
    private final boolean account;

    private static final String INSERT_ITEM = "INSERT INTO `inventoryitems` VALUES (DEFAULT, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String INSERT_EQUIP = "INSERT INTO `inventoryequipment` VALUES (DEFAULT, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final int lockCount = 400;
    private static final Lock[] locks = new Lock[lockCount];  // thanks Masterrulax for pointing out a bottleneck issue here

    static {
        for (int i = 0; i < lockCount; i++) {
            locks[i] = new ReentrantLock(true);
        }
    }

    ItemFactory(int value, boolean account) {
        this.value = value;
        this.account = account;
    }

    public int getValue() {
        return value;
    }

    /**
     * 按账号id or 角色id加载物品
     *
     * @param id 账号id or 角色id。注意：如果是仓库，这个id是storageId，而非账号id
     * @param login 是否是已装备
     * @return 物品信息
     * @throws SQLException 查询异常
     */
    public List<Pair<Item, InventoryType>> loadItems(int id, boolean login) throws SQLException {
        try (Connection con = DatabaseConnection.getConnection()) {
            return loadItems(con, id, login);
        }
    }

    private static Equip loadEquipFromResultSet(ResultSet rs) throws SQLException {
        Equip equip = new Equip(rs.getInt("itemid"), (short) rs.getInt("position"));
        Pair<Integer, Map<Integer, Integer>> skillBonus = ItemInformationProvider.getInstance().getEquipSkillBonus(rs.getInt("itemid"));
        equip.setSkillBonus(skillBonus.getRight(), skillBonus.getLeft());
        equip.setOwner(rs.getString("owner"));
        equip.setQuantity((short) rs.getInt("quantity"));
        equip.setAcc((short) rs.getInt("acc"));
        equip.setAvoid((short) rs.getInt("avoid"));
        equip.setDex((short) rs.getInt("dex"));
        equip.setHands((short) rs.getInt("hands"));
        equip.setHp((short) rs.getInt("hp"));
        equip.setInt((short) rs.getInt("int"));
        equip.setJump((short) rs.getInt("jump"));
        equip.setVicious((short) rs.getInt("vicious"));
        equip.setFlag((short) rs.getInt("flag"));
        equip.setLuk((short) rs.getInt("luk"));
        equip.setMatk((short) rs.getInt("matk"));
        equip.setMdef((short) rs.getInt("mdef"));
        equip.setMp((short) rs.getInt("mp"));
        equip.setSpeed((short) rs.getInt("speed"));
        equip.setStr((short) rs.getInt("str"));
        equip.setWatk((short) rs.getInt("watk"));
        equip.setWdef((short) rs.getInt("wdef"));
        equip.setUpgradeSlots((byte) rs.getInt("upgradeslots"));
        equip.setLevel(rs.getByte("level"));
        equip.setItemExp(rs.getInt("itemexp"));
        equip.setItemLevel(rs.getByte("itemlevel"));
        equip.setExpiration(rs.getLong("expiration"));
        equip.setGiftFrom(rs.getString("giftFrom"));
        equip.setRingId(rs.getInt("ringid"));

        return equip;
    }

    public static List<Pair<Item, Integer>> loadEquippedItems(int id, boolean isAccount, boolean login) throws SQLException {
        List<Pair<Item, Integer>> items = new ArrayList<>();

        StringBuilder query = new StringBuilder();
        query.append("SELECT * FROM ");
        query.append("(SELECT id, accountid FROM characters) AS accountterm ");
        query.append("RIGHT JOIN ");
        query.append("(SELECT * FROM (`inventoryitems` LEFT JOIN `inventoryequipment` USING(`inventoryitemid`))) AS equipterm");
        query.append(" ON accountterm.id=equipterm.characterid ");
        query.append("WHERE accountterm.`");
        query.append(isAccount ? "accountid" : "characterid");
        query.append("` = ?");
        query.append(login ? " AND `inventorytype` = " + InventoryType.EQUIPPED.getType() : "");

        try (Connection con = DatabaseConnection.getConnection()) {
            try (PreparedStatement ps = con.prepareStatement(query.toString())) {
                ps.setInt(1, id);

                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Integer cid = rs.getInt("characterid");
                        items.add(new Pair<>(loadEquipFromResultSet(rs), cid));
                    }
                }
            }
        }

        return items;
    }

    List<Pair<Item, InventoryType>> loadItems(Connection con, int id, boolean login) throws SQLException {
        List<Pair<Item, InventoryType>> items = new ArrayList<>();
        String query = "SELECT i.*, e.*" + (this == MERCHANT ? ", m.bundles" : "")
                + " FROM inventoryitems i LEFT JOIN inventoryequipment e USING (inventoryitemid)"
                + (this == MERCHANT ? " LEFT JOIN inventorymerchant m ON m.inventoryitemid = i.inventoryitemid AND m.characterid = i.characterid" : "")
                + " WHERE i.type = ? AND i." + (account ? "accountid" : "characterid") + " = ?"
                + (login ? " AND i.inventorytype = " + InventoryType.EQUIPPED.getType() : "")
                + (this == MERCHANT ? " ORDER BY i.inventoryitemid" : "");
        try (PreparedStatement ps = con.prepareStatement(query)) {
            ps.setInt(1, value);
            ps.setInt(2, id);
            try (ResultSet rs = ps.executeQuery()) {
                long previous = -1;
                while (rs.next()) {
                    InventoryType type = InventoryType.getByType(rs.getByte("inventorytype"));
                    int quantity = rs.getInt("quantity");
                    if (this == MERCHANT) {
                        long key = rs.getLong("inventoryitemid");
                        if (key == previous) {
                            throw new SQLException("Duplicate merchant item " + key);
                        }
                        previous = key;
                        int bundles = rs.getInt("bundles");
                        if (bundles <= 0 || quantity <= 0 || (long) quantity * bundles > Short.MAX_VALUE
                                || type.isEquip() && (bundles != 1 || quantity != 1 || rs.getLong("inventoryequipmentid") == 0)) {
                            throw new SQLException("Invalid merchant item " + key);
                        }
                        quantity *= bundles;
                    }
                    if (type.isEquip()) {
                        items.add(new Pair<>(loadEquipFromResultSet(rs), type));
                        continue;
                    }
                    int petId = rs.getInt("petid");
                    if (rs.wasNull()) petId = -1;
                    Item item = new Item(rs.getInt("itemid"), rs.getShort("position"), (short) quantity, petId);
                    item.setOwner(rs.getString("owner"));
                    item.setExpiration(rs.getLong("expiration"));
                    item.setGiftFrom(rs.getString("giftFrom"));
                    item.setFlag((short) rs.getInt("flag"));
                    items.add(new Pair<>(item, type));
                }
            }
        }
        return items;
    }

    private void bindItem(PreparedStatement ps, int id, Item item, InventoryType type) throws SQLException {
        ps.setInt(1, value);
        ps.setInt(account ? 3 : 2, id);
        ps.setNull(account ? 2 : 3, java.sql.Types.INTEGER);
        ps.setInt(4, item.getItemId());
        ps.setInt(5, type.getType());
        ps.setInt(6, item.getPosition());
        ps.setInt(7, item.getQuantity());
        ps.setString(8, item.getOwner());
        ps.setInt(9, item.getPetId());
        ps.setInt(10, item.getFlag());
        ps.setLong(11, item.getExpiration());
        ps.setString(12, item.getGiftFrom());
    }

    private static void bindEquip(PreparedStatement ps, long key, Equip equip) throws SQLException {
        ps.setLong(1, key);
        ps.setInt(2, equip.getUpgradeSlots());
        ps.setInt(3, equip.getLevel());
        ps.setInt(4, equip.getStr());
        ps.setInt(5, equip.getDex());
        ps.setInt(6, equip.getInt());
        ps.setInt(7, equip.getLuk());
        ps.setInt(8, equip.getHp());
        ps.setInt(9, equip.getMp());
        ps.setInt(10, equip.getWatk());
        ps.setInt(11, equip.getMatk());
        ps.setInt(12, equip.getWdef());
        ps.setInt(13, equip.getMdef());
        ps.setInt(14, equip.getAcc());
        ps.setInt(15, equip.getAvoid());
        ps.setInt(16, equip.getHands());
        ps.setInt(17, equip.getSpeed());
        ps.setInt(18, equip.getJump());
        ps.setInt(19, 0);
        ps.setInt(20, equip.getVicious());
        ps.setInt(21, equip.getItemLevel());
        ps.setInt(22, equip.getItemExp());
        ps.setInt(23, equip.getRingId());
    }

    public void saveItems(List<Pair<Item, InventoryType>> items, int id, Connection con) throws SQLException {
        saveItems(items, id, con, null, Inventory.MAX_SLOTS);
    }

    public void saveItems(List<Pair<Item, InventoryType>> items, int id, Connection con,
                          EnumSet<InventoryType> tabs, int inventorySlotLimit) throws SQLException {
        Lock lock = locks[id % lockCount];
        lock.lock();
        try {
            // 仅在调用方未开事务时自己管事务，避免 DELETE 已提交但 INSERT 失败导致物品丢失。
            // 角色快照已开启事务，此处不接管。
            boolean ownTransaction = con.getAutoCommit();
            if (ownTransaction) {
                con.setAutoCommit(false);
            }
            try {
                StringBuilder query = new StringBuilder();
                query.append("DELETE `inventoryitems`, `inventoryequipment` FROM `inventoryitems` LEFT JOIN `inventoryequipment` USING(`inventoryitemid`) WHERE `type` = ? AND `");
                query.append(account ? "accountid" : "characterid").append("` = ?");
                // 快照和雇佣商人只重写本次登录加载的格子，保留隐藏物品及其装备明细。
                if (this == INVENTORY) query.append(" AND `inventoryitems`.`position` <= ?");
                if (tabs != null) {
                    query.append(" AND inventorytype IN (");
                    for (InventoryType tab : tabs) query.append(tab.getType()).append(',');
                    query.setCharAt(query.length() - 1, ')');
                }

                try (PreparedStatement ps = con.prepareStatement(query.toString())) {
                    ps.setInt(1, value);
                    ps.setInt(2, id);
                    if (this == INVENTORY) ps.setInt(3, inventorySlotLimit);
                    ps.executeUpdate();
                }

                try (PreparedStatement psItem = con.prepareStatement(INSERT_ITEM, Statement.RETURN_GENERATED_KEYS);
                     PreparedStatement psEquip = con.prepareStatement(INSERT_EQUIP)) {
                    if (!items.isEmpty()) {
                        // 物品逐条 executeUpdate 会产生大量网络往返(见保存耗时问题),改为整批插入:
                        // 驱动对批量执行后 getGeneratedKeys() 按插入顺序返回全部自增ID(已实测验证)。
                        for (Pair<Item, InventoryType> pair : items) {
                            bindItem(psItem, id, pair.getLeft(), pair.getRight());
                            psItem.addBatch();
                        }
                        psItem.executeBatch();

                        try (ResultSet rs = psItem.getGeneratedKeys()) {
                            for (Pair<Item, InventoryType> pair : items) {
                                Item item = pair.getLeft();
                                InventoryType mit = pair.getRight();

                                if (!rs.next()) {
                                    throw new RuntimeException("Inserting item failed.");
                                }

                                if (mit.equals(InventoryType.EQUIP) || mit.equals(InventoryType.EQUIPPED)) {
                                    bindEquip(psEquip, rs.getLong(1), (Equip) item);
                                    psEquip.addBatch();
                                }
                            }
                        }
                        psEquip.executeBatch();
                    }
                }
                if (ownTransaction) {
                    con.commit();
                }
            } catch (SQLException | RuntimeException e) {
                if (ownTransaction) {
                    try {
                        con.rollback();
                    } catch (SQLException re) {
                        e.addSuppressed(re);
                    }
                }
                throw e;
            } finally {
                if (ownTransaction) {
                    try {
                        con.setAutoCommit(true);
                    } catch (SQLException se) {
                        // ignore restore failure
                    }
                }
            }
        } finally {
            lock.unlock();
        }
    }

    static long insertMerchantItem(Connection con, int owner, Item item) throws SQLException {
        long key;
        try (PreparedStatement ps = con.prepareStatement(INSERT_ITEM, Statement.RETURN_GENERATED_KEYS)) {
            MERCHANT.bindItem(ps, owner, item, item.getInventoryType());
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                if (!rs.next()) throw new SQLException("Missing merchant item key");
                key = rs.getLong(1);
            }
        }
        if (item.getInventoryType().isEquip()) {
            try (PreparedStatement ps = con.prepareStatement(INSERT_EQUIP)) {
                bindEquip(ps, key, (Equip) item);
                ps.executeUpdate();
            }
        }
        return key;
    }
}
