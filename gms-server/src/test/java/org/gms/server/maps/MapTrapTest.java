package org.gms.server.maps;

import org.gms.scripting.event.EventInstanceManager;
import org.gms.util.DatabaseConnection;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

class MapTrapTest {
    @BeforeAll
    static void boot() {
        MapleMapNetworkPlayersTest.stubHost();
    }

    private static MapleMap load(int id) {
        try (var database = mockStatic(DatabaseConnection.class, RETURNS_DEEP_STUBS)) {
            return MapFactory.loadMapFromWz(id, 0, 1, mock(EventInstanceManager.class));
        }
    }

    @Test
    void musicRoomKeepsPlacementsAndResolvedAnimationFrames() {
        var traps = load(920010400).getTraps();
        assertEquals(27, traps.size());
        assertThrows(UnsupportedOperationException.class, traps::clear);
        var spikes = traps.stream().map(MapTrap::template).filter(t -> t.moveW() == 0).toList();
        assertEquals(19, spikes.size());
        assertEquals(Set.of(2330, 2830, 3330), spikes.stream()
                .map(t -> t.frames().getLast().endMs()).collect(Collectors.toSet()));
        for (var spike : spikes) {
            assertEquals(1, spike.damage());
            assertEquals(new MapTrap.Bounds(-24, -83, 25, 0), spike.frames().get(3).hitbox());
            assertNull(spike.frames().getLast().hitbox());
        }
        assertEquals(Set.of(0, 500, -500), traps.stream().map(t -> t.template().moveW()).collect(Collectors.toSet()));
    }

    @Test
    void linkedRoomsUseTheResolvedImageAndRoomsWithoutTrapsStayEmpty() {
        var original = load(910033000).getTraps();
        assertEquals(1, original.size());
        assertEquals(original, load(910033016).getTraps());
        assertTrue(load(920010000).getTraps().isEmpty());
    }

    @Test
    void loadsStaticObjectsAndAnimatedHazardsOutsidePartyQuests() {
        var field = load(100000003).getTraps();
        var thorn = field.stream().filter(t -> t.x() == 1836).findFirst().orElseThrow().template();
        assertEquals(40, thorn.damage());
        assertEquals(new MapTrap.Bounds(-2, 6, 3, 18), thorn.bounds());
        assertEquals(120, thorn.frames().getFirst().endMs());
        var steam = load(105060000).getTraps();
        assertEquals(38, steam.size());
        assertTrue(steam.stream().anyMatch(t -> t.template().damage() == 10));
        assertEquals(67, load(280020000).getTraps().size());
        assertEquals(74, load(280020001).getTraps().size());
        assertTrue(load(980040000).getTraps().isEmpty()); // zero-damage targetField triggers
    }

    @Test
    void resolvesBothMotionAxesPeriodsAndMirroredFrames() {
        var mixed = load(105040313).getTraps();
        assertEquals(24, mixed.size());
        var vertical = mixed.stream().filter(t -> t.x() == 450).findFirst().orElseThrow().template();
        assertEquals(0, vertical.moveW());
        assertEquals(200, vertical.moveH());
        assertEquals(2000, vertical.periodMs());
        assertTrue(load(105040314).getTraps().stream().anyMatch(t -> t.template().moveW() == 100
                && t.template().moveH() == 80 && t.template().periodMs() == 4000));
        assertTrue(load(105040316).getTraps().stream().anyMatch(t -> t.flipped()
                && t.template().frames().getFirst().direction() == 9));
    }

    @Test
    void objectSetsSupplyTheirOwnDamageAndMotion() {
        var menhirs = load(610030300).getTraps();
        assertEquals(6, menhirs.size());
        assertEquals(100, menhirs.getFirst().template().forceHp());
        var chase = load(670010600).getTraps();
        assertEquals(222, chase.size());
        assertTrue(chase.stream().anyMatch(t -> t.flipped() && t.flowX() == 28 && t.template().moveH() == 120));
    }

    @Test
    void menhirActivationChangesOnlyTheNamedLayerInItsOwnInstance() {
        MapleMap map = load(610030300);
        var idle = map.getTraps();
        var other = load(610030300);
        long before = System.currentTimeMillis();
        map.moveEnvironment("menhir2", 1);
        var moving = map.getTraps();
        assertEquals(idle, other.getTraps());
        for (int i = 0; i < idle.size(); i++) {
            var trap = moving.get(i);
            if (trap.states().name().equals("menhir2")) {
                assertEquals(0, idle.get(i).template().moveW());
                assertEquals(450, trap.template().moveW());
                assertEquals(9500, trap.template().periodMs());
                assertTrue(trap.changedAt() >= before);
            } else {
                assertSame(idle.get(i), trap);
            }
        }
        assertNotSame(idle, moving);
        map.moveEnvironment("menhir2", 0);
        assertEquals(idle.stream().map(MapTrap::template).toList(), map.getTraps().stream().map(MapTrap::template).toList());
    }

    @Test
    void dormantLayersBecomeDamagingOnlyInTheirObstacleState() {
        assertEquals(7, load(920010910).getTraps().size());
        assertEquals(8, load(920010920).getTraps().size());
        assertEquals(12, load(920010930).getTraps().size());
        var room = load(610030400);
        assertEquals(63, room.getTraps().size());
        assertTrue(room.getTraps().stream().allMatch(t -> t.template() == null));
        room.toggleEnvironment("a1");
        var active = room.getTraps().stream().filter(t -> t.template() != null).toList();
        assertEquals(1, active.size());
        assertEquals(5, active.getFirst().template().repeatFrom());
        room.toggleEnvironment("a1");
        assertTrue(room.getTraps().stream().allMatch(t -> t.template() == null));
    }
}
