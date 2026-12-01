package org.gms.scripting.reactor;

import org.gms.client.Character;
import org.gms.client.Client;
import org.gms.manager.ServerManager;
import org.gms.scripting.event.EventInstanceManager;
import org.gms.server.maps.MapleMap;
import org.gms.server.maps.Reactor;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class ReactorActionManagerTest {
    @Test
    void delayedTriggerUsesTheReactorsRoomAndInstanceAfterTheActivatorLeaves() {
        try (var server = mockStatic(ServerManager.class)) {
            server.when(ServerManager::getApplicationContext).thenReturn(mock(ApplicationContext.class));
            MapleMap storage = mock(MapleMap.class);
            EventInstanceManager instance = mock(EventInstanceManager.class);
            when(storage.getEventInstance()).thenReturn(instance);
            Reactor reactor = mock(Reactor.class);
            when(reactor.getMap()).thenReturn(storage);

            Client client = mock(Client.class);
            Character activator = mock(Character.class);
            when(client.getPlayer()).thenReturn(activator);
            when(activator.getMap()).thenReturn(mock(MapleMap.class));
            ReactorActionManager actions = new ReactorActionManager(client, reactor, null);

            assertSame(storage, actions.getMap());
            assertSame(instance, actions.getEventInstance());
            assertSame(activator, actions.getPlayer());
        }
    }
}
