package org.gms.scripting.event;

import org.gms.client.Character;
import org.gms.manager.ServerManager;
import org.gms.net.server.Server;
import org.gms.net.server.channel.Channel;
import org.gms.net.server.world.World;
import org.gms.property.ServiceProperty;
import org.gms.server.ThreadManager;
import org.gms.server.TimerManager;
import org.gms.service.ConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.context.ApplicationContext;

import javax.script.Invocable;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.locks.ReentrantLock;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EventInstanceDisposalTest {
    private final Invocable script = mock(Invocable.class);
    private final ThreadManager threads = mock(ThreadManager.class);
    private final TimerManager timer = mock(TimerManager.class);
    private MockedStatic<ServerManager> beans;
    private EventManager events;
    private EventInstanceManager instance;

    @BeforeEach
    void setUp() {
        ApplicationContext context = mock(ApplicationContext.class, RETURNS_DEEP_STUBS);
        ConfigService configs = mock(ConfigService.class);
        when(configs.loadGameConfigs()).thenReturn(List.of());
        when(context.getBean(ConfigService.class)).thenReturn(configs);
        ServiceProperty properties = new ServiceProperty();
        properties.setLanguage("zh-CN");
        when(context.getBean(ServiceProperty.class)).thenReturn(properties);
        beans = mockStatic(ServerManager.class);
        beans.when(ServerManager::getApplicationContext).thenReturn(context);

        Channel channel = mock(Channel.class);
        World world = mock(World.class);
        Server server = mock(Server.class);
        when(server.getWorld(channel.getWorld())).thenReturn(world);
        try (var servers = mockStatic(Server.class)) {
            servers.when(Server::getInstance).thenReturn(server);
            events = spy(new EventManager(channel, script, "disposal-test"));
            doNothing().when(events).disposeInstance("disposal-test");
            instance = new EventInstanceManager(events, "disposal-test");
        }
    }

    @AfterEach
    void restoreHost() {
        if (beans != null) beans.close();
    }

    @Test
    void timeoutCanDisposeWhileEmptyDisposalAndAnotherCallbackWait() throws Exception {
        var timeoutEntered = new CountDownLatch(1);
        var finishTimeout = new CountDownLatch(1);
        when(script.invokeFunction("scheduledTimeout", instance)).thenAnswer(call -> {
            timeoutEntered.countDown();
            assertTrue(finishTimeout.await(5, SECONDS));
            instance.dispose();
            return null;
        });
        var timeout = new FutureTask<>(() -> {
            try (var threadManager = mockStatic(ThreadManager.class);
                 var timers = mockStatic(TimerManager.class)) {
                threadManager.when(ThreadManager::getInstance).thenReturn(threads);
                timers.when(TimerManager::getInstance).thenReturn(timer);
                // Enter through the engine, as EventManager callbacks can bypass the instance.
                return events.getIv().invokeFunction("scheduledTimeout", instance);
            }
        });
        var emptyDisposal = new FutureTask<>(instance::disposeIfEmpty, null);
        var lateCallback = new FutureTask<>(() -> instance.invokeScriptFunction("scheduledCallback", instance));
        Thread.ofPlatform().daemon().start(timeout);
        try {
            assertTrue(timeoutEntered.await(5, SECONDS));
            assertQueued(Thread.ofPlatform().daemon().start(emptyDisposal));
            assertQueued(Thread.ofPlatform().daemon().start(lateCallback));
        } finally {
            finishTimeout.countDown();
        }

        timeout.get(5, SECONDS);
        emptyDisposal.get(5, SECONDS);
        assertNull(lateCallback.get(5, SECONDS));
        assertTrue(instance.isEventDisposed());
        verify(script).invokeFunction("dispose", instance);
        verify(script, never()).invokeFunction("scheduledCallback", instance);
    }

    @Test
    void emptyDisposalPreservesAnOccupiedInstanceAndClosesAdmissionBeforeTheCallback() throws Exception {
        Character member = character(1);
        Character lateMember = character(2);
        instance.registerPlayer(member, false);
        instance.disposeIfEmpty();
        assertFalse(instance.isEventDisposed());
        assertEquals(List.of(member), instance.getPlayers());
        verify(script, never()).invokeFunction("dispose", instance);

        instance.unregisterPlayer(member);
        when(script.invokeFunction("dispose", instance)).thenAnswer(call -> {
            instance.registerPlayer(lateMember, false);
            assertEquals(0, instance.getPlayerCount());
            instance.dispose(); // A dispose callback can reenter, but must not run twice.
            return null;
        });
        try (var threadManager = mockStatic(ThreadManager.class);
             var timers = mockStatic(TimerManager.class)) {
            threadManager.when(ThreadManager::getInstance).thenReturn(threads);
            timers.when(TimerManager::getInstance).thenReturn(timer);
            instance.disposeIfEmpty();
        }

        assertTrue(instance.isEventDisposed());
        verify(script).invokeFunction("dispose", instance);
        verify(lateMember, never()).setEventInstance(instance);
    }

    private void assertQueued(Thread thread) {
        var lock = (ReentrantLock) events.scriptInvocationLock();
        long deadline = System.nanoTime() + SECONDS.toNanos(5);
        while (!lock.hasQueuedThread(thread) && thread.isAlive() && System.nanoTime() < deadline) {
            Thread.yield();
        }
        assertTrue(lock.hasQueuedThread(thread), "the operation must wait on the script already running");
    }

    private static Character character(int id) {
        Character character = mock(Character.class);
        when(character.getId()).thenReturn(id);
        when(character.isLoggedInWorld()).thenReturn(true);
        return character;
    }
}
