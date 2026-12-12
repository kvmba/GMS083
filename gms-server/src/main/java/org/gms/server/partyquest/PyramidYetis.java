package org.gms.server.partyquest;

import org.gms.constants.id.MobId;
import org.gms.server.life.LifeFactory;
import org.gms.server.life.Monster;
import org.gms.server.maps.MapleMap;

import java.awt.Point;

/** One pair of spawn slots per run. Map operations must never hold the Pyramid gauge lock. */
final class PyramidYetis {
    private final Monster[] slots = new Monster[2];
    private final int[] remaining = new int[2];
    private MapleMap room;
    private int count;

    void start(MapleMap room, int stageIndex) {
        this.room = room;
        // The left slot opens midway through stage 2, the right midway through stage 4.
        // Each is visible from the start of every subsequent stage.
        count = (stageIndex + 1) / 2;
        for (int i = 0; i < count; i++) {
            int id = stageIndex == 2 * i + 1 ? MobId.PHARAOH_YETI_DELAYED : MobId.PHARAOH_YETI;
            room.spawnMonsterOnGroundBelow(createForm(i, id), new Point(i == 0 ? -370 : 369, 100));
        }
    }

    synchronized void tick(int mapId) {
        if (room == null || room.getId() != mapId) {
            return;
        }
        for (int i = 0; i < count; i++) {
            if (remaining[i] > 0 && --remaining[i] == 0) {
                changeForm(i);
            }
        }
    }

    synchronized void applyRage(int mapId) {
        if (room == null || room.getId() != mapId) {
            return;
        }
        for (int i = 0; i < count; i++) {
            if (slots[i].getId() == MobId.PHARAOH_YETI) {
                changeForm(i);
            }
        }
    }

    private void changeForm(int slot) {
        Monster current = slots[slot];
        room.killMonster(current, null, false);
        Monster next = createForm(slot, current.getStats().getRevives().getFirst());
        next.setPosition(room.getGroundBelow(current.getPosition()));
        next.setFh(current.getFh());
        room.spawnMonster(next);
    }

    private Monster createForm(int slot, int id) {
        Monster mob = LifeFactory.getMonster(id);
        // WZ defines the 90s initial delay and 15s recovery. A generic removeAfter just
        // despawns the mob; the stage clock must advance its revive chain instead.
        remaining[slot] = mob.getRemoveAfter();
        mob.getStats().setRemoveAfter(0);
        slots[slot] = mob;
        return mob;
    }

    synchronized void clear() {
        for (int i = 0; i < count; i++) {
            room.killMonster(slots[i], null, false);
            slots[i] = null;
        }
        count = 0;
        room = null;
    }
}
