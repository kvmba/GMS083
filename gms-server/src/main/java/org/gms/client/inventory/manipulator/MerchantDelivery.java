package org.gms.client.inventory.manipulator;

import org.gms.client.Character;
import org.gms.client.Client;
import org.gms.client.inventory.Inventory;
import org.gms.client.inventory.InventoryType;
import org.gms.client.inventory.Item;
import org.gms.client.inventory.MerchantStorage;
import org.gms.constants.inventory.ItemConstants;
import org.gms.server.ItemInformationProvider;
import org.gms.util.InventoryOperationBatch;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 先为整批商品分配位置，数据库提交后才改背包、发包。传入的物品均为脱离货架的副本。 */
public final class MerchantDelivery implements AutoCloseable {
    private final Client client;
    private final Character chr;
    private final List<Inventory> locked = new ArrayList<>();
    private final Map<Item, Short> stacks = new LinkedHashMap<>();
    private final List<Item> additions = new ArrayList<>();

    public MerchantDelivery(Client client) {
        this.client = client;
        chr = client.getPlayer();
    }

    public boolean prepare(List<Item> items) {
        return prepare(items, null);
    }

    /** 弗雷德里克允许把历史寄存中当前不能持有的唯一物品留到下次领取。 */
    public boolean prepare(List<Item> items, List<Item> deferred) {
        EnumSet<InventoryType> types = EnumSet.noneOf(InventoryType.class);
        for (Item item : items) types.add(item.getInventoryType());
        // 多个背包始终按同一顺序加锁，直到最后一个变更包入队。
        for (InventoryType type : types) {
            Inventory inv = chr.getInventory(type);
            inv.lockInventory();
            locked.add(inv);
        }
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        for (Inventory inv : locked) {
            int first = additions.size();
            for (Item item : items) {
                if (item.getInventoryType() != inv.getType()) continue;
                int id = item.getItemId();
                short quantity = item.getQuantity();
                if (ii.isPickupRestricted(id)) {
                    boolean duplicate = chr.haveItemWithId(id, true);
                    for (int i = first; !duplicate && i < additions.size(); i++) {
                        duplicate = additions.get(i).getItemId() == id;
                    }
                    if (duplicate || quantity > 1) {
                        if (deferred == null) return false;
                        if (duplicate) {
                            deferred.add(item);
                            continue;
                        }
                        Item remainder = item.copy();
                        remainder.setGiftFrom(item.getGiftFrom());
                        remainder.setQuantity((short) (quantity - 1));
                        deferred.add(remainder);
                        quantity = 1;
                        item.setQuantity(quantity);
                    }
                }
                if (inv.isEquipInventory() || ItemConstants.isRechargeable(id) || item.getPetId() != -1) {
                    if ((inv.isEquipInventory() && quantity != 1) || inv.isFull(additions.size() - first)) return false;
                    additions.add(item);
                    continue;
                }
                short limit = ii.getSlotMax(client, id);
                if (limit <= 0 || quantity <= 0) return false;
                for (Item stack : inv.listById(id)) {
                    if (!matches(stack, item)) continue;
                    short old = stacks.getOrDefault(stack, stack.getQuantity());
                    if (old >= limit) continue;
                    short next = (short) Math.min(limit, old + quantity);
                    stacks.put(stack, next);
                    quantity -= next - old;
                    if (quantity == 0) break;
                }
                for (int i = first; quantity > 0 && i < additions.size(); i++) {
                    Item stack = additions.get(i);
                    if (stack.getItemId() != id || !matches(stack, item)) continue;
                    int added = Math.min(quantity, limit - stack.getQuantity());
                    stack.setQuantity((short) (stack.getQuantity() + added));
                    quantity -= added;
                }
                while (quantity > 0) {
                    if (inv.isFull(additions.size() - first)) return false;
                    Item part = quantity > limit ? item.copy() : item;
                    part.setQuantity((short) Math.min(limit, quantity));
                    additions.add(part);
                    quantity -= part.getQuantity();
                }
            }
            short slot = 1;
            for (int i = first; i < additions.size(); i++) {
                while (inv.getItem(slot) != null) slot++;
                additions.get(i).setPosition(slot++);
            }
        }
        return true;
    }

    private static boolean matches(Item stack, Item item) {
        return stack.getFlag() == item.getFlag() && stack.getOwner().equals(item.getOwner())
                && stack.getExpiration() == item.getExpiration();
    }

    public boolean isEmpty() {
        return stacks.isEmpty() && additions.isEmpty();
    }

    public void persist(MerchantStorage storage) throws SQLException {
        if (!isEmpty()) storage.saveInventory(chr, locked, stacks, additions);
    }

    public void deliver() {
        for (var entry : stacks.entrySet()) entry.getKey().setQuantity(entry.getValue());
        for (Item item : additions) {
            chr.getInventory(item.getInventoryType()).addItemFromDB(item);
            if (InventoryManipulator.isSandboxItem(item)) chr.setHasSandboxItem();
        }
        try (var batch = new InventoryOperationBatch(client, true)) {
            for (Item stack : stacks.keySet()) batch.add(1, stack);
            for (Item item : additions) batch.add(0, item);
        }
    }

    @Override
    public void close() {
        for (int i = locked.size() - 1; i >= 0; i--) locked.get(i).unlockInventory();
    }
}
