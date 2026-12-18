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
/**
 *2013002.js - Minerva the Goddess
 *@author Ronan
 */
var status = 0;

function start() {
    status = -1;
    action(1, 0, 0);
}

function bindDiary() {
    const InventoryType = Java.type('org.gms.client.inventory.InventoryType');
    const etc = cm.getPlayer().getInventory(InventoryType.ETC);
    const diaryId = 4161014;
    const pages = Array(10).fill(null);
    etc.lockInventory();
    try {
        let hasRoom = !etc.isFull();
        for (const item of etc) {
            const id = item.getItemId();
            if (id === diaryId) return false;
            const index = id - 4001064;
            if (index < 0 || index >= pages.length) continue;
            // 同一页分成多叠时优先消耗单张，满背包也能腾出一格。
            const single = item.getQuantity() === 1;
            if (single || !pages[index]) pages[index] = item;
            if (single) hasRoom = true;
        }
        if (!hasRoom || pages.includes(null)) return false;

        const Item = Java.type('org.gms.client.inventory.Item');
        const InventoryOperationBatch = Java.type('org.gms.util.InventoryOperationBatch');
        const diary = new Item(diaryId, 0, 1);
        const changes = new InventoryOperationBatch(cm.getClient(), true);
        try {
            for (const page of pages) {
                etc.removeItem(page.getPosition());
                changes.add(page.getQuantity() === 0 ? 3 : 1, page);
            }
            etc.addItem(diary);
            changes.add(0, diary);
            return true;
        } finally {
            changes.close();
        }
    } finally {
        etc.unlockInventory();
    }
}

function action(mode, type, selection) {
    if (mode < 1) {
        cm.dispose();
    } else {
        status++;
        if (cm.getPlayer().getMapId() == 920010100) { //Center tower
            if (status == 0) {
                cm.sendYesNo("我已经解除了阻止通往塔楼监狱储藏室的咒语。你可能会在那里找到一些好东西……或者，你可能想现在离开。你准备好离开了吗？");
            } else if (status == 1) {
                cm.warp(920011300, 0);
                cm.dispose();
            }

        } else if (cm.getPlayer().getMapId() == 920011100) {
            if (status == 0) {
                cm.sendYesNo("所以，你准备好退出了吗？");
            } else if (status == 1) {
                cm.warp(920011300, 0);
                cm.dispose();
            }

        } else if (cm.getPlayer().getMapId() == 920011300) {
            if (status == 0) {
                var diary = bindDiary() ? "我已将你收集的十张散页装订成了#b#t4161014##k。\r\n" : "";
                cm.sendNext(diary + "谢谢你不仅修复了雕像，还救出了我，让我脱离困境。愿女神的祝福与你同在，直到最后……作为感激之情，请接受这份纪念品，以表彰你的勇敢。");
            } else if (status == 1) {
                if (cm.getEventInstance().giveEventReward(cm.getPlayer())) {
                    cm.warp(200080101, 0);
                    cm.dispose();
                } else {
                    cm.sendOk("请先在您的背包中腾出空间。");
                    cm.dispose();
                }
            }
        }
    }
}
