package org.gms.scripting.reactor;

import org.gms.client.Character;
import org.gms.client.Client;
import org.gms.manager.ServerManager;
import org.gms.net.server.world.World;
import org.gms.property.ServiceProperty;
import org.gms.scripting.event.EventInstanceManager;
import org.gms.server.TimerManager;
import org.gms.server.maps.MapleMap;
import org.gms.server.maps.Reactor;
import org.gms.server.maps.ReactorDropEntry;
import org.gms.util.DatabaseConnection;
import org.gms.util.I18nUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationContext;

import java.awt.Point;
import java.sql.Connection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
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

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void storagePrizeStillDropsIfTheActivatorDisconnects(boolean beforeTheScript) {
        try (var server = mockStatic(ServerManager.class);
             var database = mockStatic(DatabaseConnection.class);
             var timers = mockStatic(TimerManager.class);
             var scripts = mockStatic(ReactorScriptManager.class)) {
            var context = mock(ApplicationContext.class);
            var service = mock(ServiceProperty.class);
            when(service.getLanguage()).thenReturn("zh-CN");
            when(context.getBean(ServiceProperty.class)).thenReturn(service);
            server.when(ServerManager::getApplicationContext).thenReturn(context);
            database.when(DatabaseConnection::getConnection).thenReturn(mock(Connection.class, RETURNS_DEEP_STUBS));

            var map = mock(MapleMap.class);
            var instance = mock(EventInstanceManager.class);
            var leader = mock(Character.class);
            var activator = mock(Character.class);
            var client = mock(Client.class);
            when(map.getEventInstance()).thenReturn(instance);
            when(map.getWorldServer()).thenReturn(mock(World.class));
            when(instance.getLeader()).thenReturn(leader);
            when(activator.getEventInstance()).thenReturn(instance);
            when(activator.getDropRate()).thenReturn(1.0f);
            when(leader.getDropRate()).thenReturn(1.0f);
            when(client.getPlayer()).thenReturn(beforeTheScript ? null : activator);
            var reactor = mock(Reactor.class);
            when(reactor.getId()).thenReturn(2001002);
            when(reactor.getMap()).thenReturn(map);
            when(reactor.getPosition()).thenReturn(new Point(-222, -520));

            var scriptManager = mock(ReactorScriptManager.class);
            scripts.when(ReactorScriptManager::getInstance).thenReturn(scriptManager);
            when(scriptManager.getDrops(2001002)).thenReturn(List.of(new ReactorDropEntry(4001045, 1, -1)));
            var timer = mock(TimerManager.class);
            timers.when(TimerManager::getInstance).thenReturn(timer);
            var task = ArgumentCaptor.forClass(Runnable.class);

            new ReactorActionManager(client, reactor, null).dropItems();
            when(client.getPlayer()).thenReturn(null);
            verify(timer).register(task.capture(), anyLong());
            try (var messages = mockStatic(I18nUtil.class)) {
                messages.when(() -> I18nUtil.getMessage(anyString())).thenAnswer(call -> call.getArgument(0));
                task.getValue().run();
            }

            verify(map).dropFromReactor(eq(beforeTheScript ? leader : activator), eq(reactor),
                    argThat(item -> item.getItemId() == 4001045 && item.getQuantity() == 1), any(Point.class), eq((short) -1));
        }
    }
}
