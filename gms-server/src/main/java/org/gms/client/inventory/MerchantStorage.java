package org.gms.client.inventory;

import org.gms.client.Character;
import org.gms.client.processor.npc.FredrickProcessor;
import org.gms.util.DatabaseConnection;
import org.gms.util.Pair;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/** 雇佣商店的库存、收益和寄存时间共用一次提交。 */
public final class MerchantStorage implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(MerchantStorage.class);
    private final Connection con;
    private boolean committed;

    public MerchantStorage() throws SQLException {
        con = DatabaseConnection.getConnection();
        try {
            con.setAutoCommit(false);
        } catch (SQLException e) {
            con.close();
            throw e;
        }
    }

    public static MerchantStorage forCharacter(Character chr) throws SQLException {
        chr.prepareMerchantSave();
        return new MerchantStorage();
    }

    public void saveWallet(int id, int mesos) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("UPDATE characters SET meso = ? WHERE id = ?")) {
            ps.setInt(1, mesos);
            ps.setInt(2, id);
            ps.executeUpdate();
        }
    }

    /** 背包槽位可能自上次存档起已移动。按受影响的栏位写入提交后的状态，保留货架和其他栏位。 */
    public void saveInventory(Character chr, List<Inventory> locked, Map<Item, Short> quantities,
                              List<Item> additions) throws SQLException {
        var tabs = EnumSet.noneOf(InventoryType.class);
        var items = new ArrayList<Pair<Item, InventoryType>>();
        for (Inventory inv : locked) {
            InventoryType type = inv.getType();
            tabs.add(type);
            for (Item current : inv.inventory.values()) {
                Short next = quantities.get(current);
                if (next == null) {
                    items.add(new Pair<>(current, type));
                } else if (next > 0) {
                    Item copy = current.copy();
                    copy.setQuantity(next);
                    copy.setGiftFrom(current.getGiftFrom());
                    items.add(new Pair<>(copy, type));
                }
            }
        }
        for (Item item : additions) items.add(new Pair<>(item, item.getInventoryType()));
        // 上架刚脱下的装备时，不能留下旧的穿戴记录。
        Inventory equipped = tabs.contains(InventoryType.EQUIP) ? chr.getInventory(InventoryType.EQUIPPED) : null;
        if (equipped != null) equipped.lockInventory();
        try {
            if (equipped != null) {
                tabs.add(InventoryType.EQUIPPED);
                for (Item item : equipped.inventory.values()) items.add(new Pair<>(item, InventoryType.EQUIPPED));
            }
            ItemFactory.INVENTORY.saveItems(items, chr.getId(), con, tabs, chr.getInventorySlotLimit());
        } finally {
            if (equipped != null) equipped.unlockInventory();
        }
    }

    public void commit() throws SQLException {
        con.commit();
        committed = true;
    }

    @Override
    public void close() throws SQLException {
        try (con) {
            if (!committed) con.rollback();
        } catch (SQLException e) {
            // 提交已经成功时，归还连接失败不能让上架方保留原物品。
            if (!committed) throw e;
            log.error("Failed to close committed merchant connection", e);
        }
    }

    public static boolean hasPending(int owner) throws SQLException {
        try (Connection con = DatabaseConnection.getConnection();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT 1 FROM characters c WHERE c.id = ? AND (c.MerchantMesos <> 0
                         OR EXISTS (SELECT 1 FROM inventoryitems WHERE characterid = c.id AND type = 6))
                     """)) {
            ps.setInt(1, owner);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    public long list(int owner, Item item, short bundles) throws SQLException {
        long key = insert(owner, item, bundles);
        touch(owner);
        return key;
    }

    private long insert(int owner, Item item, short bundles) throws SQLException {
        long key = ItemFactory.insertMerchantItem(con, owner, item);
        try (PreparedStatement ps = con.prepareStatement(
                "INSERT INTO inventorymerchant (inventoryitemid, characterid, bundles) VALUES (?, ?, ?)")) {
            ps.setLong(1, key);
            ps.setInt(2, owner);
            ps.setInt(3, bundles);
            ps.executeUpdate();
        }
        return key;
    }

    /** 兼容历史重复的唯一物品；留存部分沿用原寄存时间。 */
    public void finishClaim(int owner, List<Item> deferred) throws SQLException {
        clearItems(owner);
        setBalance(owner, 0);
        if (deferred.isEmpty()) {
            clearLog(owner);
        } else {
            for (Item item : deferred) insert(owner, item, (short) 1);
        }
    }

    public void reduce(int owner, long key, short before, short after, boolean equip) throws SQLException {
        String sql = after == 0 ? """
                DELETE i, m, e FROM inventoryitems i
                JOIN inventorymerchant m ON m.inventoryitemid = i.inventoryitemid AND m.characterid = i.characterid
                LEFT JOIN inventoryequipment e ON e.inventoryitemid = i.inventoryitemid
                WHERE i.inventoryitemid = ? AND i.characterid = ? AND i.type = 6 AND m.bundles = ?
                """ : """
                UPDATE inventorymerchant m JOIN inventoryitems i
                ON m.inventoryitemid = i.inventoryitemid AND m.characterid = i.characterid
                SET m.bundles = ? WHERE i.inventoryitemid = ? AND i.characterid = ? AND i.type = 6 AND m.bundles = ?
                """;
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            int index = 1;
            if (after != 0) ps.setShort(index++, after);
            ps.setLong(index++, key);
            ps.setInt(index++, owner);
            ps.setShort(index, before);
            int expected = after != 0 ? 1 : (equip ? 3 : 2);
            if (ps.executeUpdate() != expected) {
                throw new SQLException("Merchant stock changed: owner=" + owner + ", key=" + key);
            }
        }
        touch(owner);
    }

    public void touch(int owner) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO fredstorage (cid, daynotes, `timestamp`) VALUES (?, 0, CURRENT_TIMESTAMP)
                ON DUPLICATE KEY UPDATE daynotes = 0, `timestamp` = CURRENT_TIMESTAMP
                """)) {
            ps.setInt(1, owner);
            ps.executeUpdate();
        }
    }

    public OptionalInt credit(int owner, int proceeds) throws SQLException {
        int balance;
        try (PreparedStatement ps = con.prepareStatement("SELECT MerchantMesos FROM characters WHERE id = ? FOR UPDATE")) {
            ps.setInt(1, owner);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new SQLException("Missing merchant owner " + owner);
                int current = rs.getInt(1);
                if (current > Integer.MAX_VALUE - proceeds) return OptionalInt.empty();
                balance = current + proceeds;
            }
        }
        setBalance(owner, balance);
        return OptionalInt.of(balance);
    }

    public void setBalance(int owner, int balance) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("UPDATE characters SET MerchantMesos = ? WHERE id = ?")) {
            ps.setInt(1, balance);
            ps.setInt(2, owner);
            ps.executeUpdate();
        }
    }

    public int netBalance(int owner) throws SQLException {
        return netBalance(con, owner, true);
    }

    public static int netBalance(Connection con, int owner, boolean lock) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT c.MerchantMesos, f.`timestamp` FROM characters c LEFT JOIN fredstorage f ON f.cid = c.id
                WHERE c.id = ?
                """ + (lock ? " FOR UPDATE" : ""))) {
            ps.setInt(1, owner);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new SQLException("Missing merchant owner " + owner);
                int days = FredrickProcessor.timestampElapsedDays(rs.getTimestamp(2), System.currentTimeMillis());
                return (int) (rs.getLong(1) * (100 - Math.min(days, 100)) / 100);
            }
        }
    }

    public List<Pair<Item, InventoryType>> loadItems(int owner) throws SQLException {
        return ItemFactory.MERCHANT.loadItems(con, owner, false);
    }

    /** 关店时不能在库存冲突后继续按旧货架发货。只核对实际在售的记录，忽略历史孤立行。 */
    public void verifyStock(int owner, Map<Long, Short> expected) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT i.inventoryitemid, m.bundles FROM inventoryitems i
                LEFT JOIN inventorymerchant m ON m.inventoryitemid = i.inventoryitemid AND m.characterid = i.characterid
                WHERE i.characterid = ? AND i.type = 6 FOR UPDATE
                """)) {
            ps.setInt(1, owner);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (!expected.remove(rs.getLong(1), rs.getShort(2))) {
                        throw new SQLException("Merchant stock mismatch for " + owner);
                    }
                }
                if (!expected.isEmpty()) throw new SQLException("Missing merchant stock for " + owner);
            }
        }
    }

    /** 清掉这家店的旧关联行；背包、仓库等其它来源的物品不能跟着删。 */
    public void clearItems(int owner) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("DELETE FROM inventorymerchant WHERE characterid = ?")) {
            ps.setInt(1, owner);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = con.prepareStatement("""
                DELETE i, e FROM inventoryitems i LEFT JOIN inventoryequipment e USING (inventoryitemid)
                WHERE i.characterid = ? AND i.type = 6
                """)) {
            ps.setInt(1, owner);
            ps.executeUpdate();
        }
    }

    public void clearLog(int owner) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("DELETE FROM fredstorage WHERE cid = ?")) {
            ps.setInt(1, owner);
            ps.executeUpdate();
        }
    }

    /** 定时扫描和实际回收之间可能已经重新开店。只有寄存记录仍然过期才回收。 */
    public boolean expire(int owner) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                DELETE f FROM fredstorage f LEFT JOIN characters c ON c.id = f.cid
                WHERE f.cid = ? AND (c.id IS NULL OR f.`timestamp` <= CURRENT_TIMESTAMP - INTERVAL 101 DAY)
                """)) {
            ps.setInt(1, owner);
            if (ps.executeUpdate() == 0) return false;
        }
        clearItems(owner);
        setBalance(owner, 0);
        return true;
    }
}
