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
            // Prefer single copies so a full inventory can reuse the vacated slot.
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
                cm.sendYesNo("I have lifted the spell that was blocking the access to the tower's jail storages. You may find some goodies down there... Alternatively, you may want to be leaving now. Are you ready to exit?");
            } else if (status == 1) {
                cm.warp(920011300, 0);
                cm.dispose();
            }

        } else if (cm.getPlayer().getMapId() == 920011100) {
            if (status == 0) {
                cm.sendYesNo("So, are you ready to exit?");
            } else if (status == 1) {
                cm.warp(920011300, 0);
                cm.dispose();
            }

        } else if (cm.getPlayer().getMapId() == 920011300) {
            if (status == 0) {
                var diary = bindDiary() ? "I've bound the ten pages you collected into the #b#t4161014##k.\r\n" : "";
                cm.sendNext(diary + "Thank you for not only restoring the statue, but rescuing me, Minerva, from the entrapment. May the blessing of the goddess be with you till the end... As a token of gratitude, please accept this memento for your bravery.");
            } else if (status == 1) {
                if (cm.getEventInstance().giveEventReward(cm.getPlayer())) {
                    cm.warp(200080101, 0);
                    cm.dispose();
                } else {
                    cm.sendOk("Please make room on your inventory first.");
                    cm.dispose();
                }
            }
        }
    }
}
