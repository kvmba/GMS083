package org.gms.extension.event;

import org.gms.extension.api.HostEvent;
import org.gms.server.life.Monster;
import org.gms.server.maps.MapleMap;

/** Accepted attackN action. The index is zero-based; the origin precedes the movement path. */
public record MonsterAttackEvent(MapleMap map, Monster monster, int attackIndex,
                                 boolean facingLeft, int x, int y) implements HostEvent {
}
