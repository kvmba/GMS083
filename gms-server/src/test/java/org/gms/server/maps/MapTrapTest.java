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
}
