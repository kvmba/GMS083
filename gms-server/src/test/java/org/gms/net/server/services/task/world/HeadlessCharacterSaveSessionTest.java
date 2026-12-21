package org.gms.net.server.services.task.world;

import org.gms.client.Character.SaveResult;
import org.gms.manager.ServerManager;
import org.gms.property.ServiceProperty;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HeadlessCharacterSaveSessionTest {
    @BeforeAll
    static void initializeMessages() {
        var context = new StaticApplicationContext();
        var properties = new ServiceProperty();
        properties.setLanguage("zh-CN");
        var messages = context.getStaticMessageSource();
        messages.setUseCodeAsDefaultMessage(true);
        context.getBeanFactory().registerSingleton("serviceProperty", properties);
        context.getBeanFactory().registerSingleton("logSource", messages);
        context.getBeanFactory().registerSingleton("exceptionSource", messages);
        context.refresh();
        new ServerManager().setApplicationContext(context);
    }

    @Test
    void directWritesWaitForThePreviousSessionAndPendingSnapshots() {
        var tasks = new java.util.ArrayDeque<Runnable>();
        var saves = new CharacterSaveService(tasks::add, (task, delay) -> {}, () -> 1, () -> 1);
        var old = saves.openSession(10, 20, 100, 1);
        assertTrue(saves.canWriteDirectly(old));
        saves.submit(old, true, true, () -> SaveResult.SAVED, () -> {});
        var next = saves.openMigrationSession(old, 10, 20, 101, 2);
        assertFalse(saves.canWriteDirectly(old));
        assertFalse(saves.canWriteDirectly(next));
        saves.submit(next, false, false, () -> SaveResult.SAVED, () -> {});
        tasks.remove().run();
        assertFalse(saves.canWriteDirectly(next));
        tasks.remove().run();
        assertTrue(saves.canWriteDirectly(next));
    }

    @Test
    void failedLogoutKeepsTheSessionForAFreshSave() {
        CharacterSaveService saves = new CharacterSaveService(Runnable::run, (task, delay) -> {}, () -> 1, () -> 1);
        var session = saves.openSession(10, 20, 100, -1, true);

        assertEquals(SaveResult.DISCARDED, saves.submit(
                session, true, true, () -> SaveResult.FAILED, () -> {}).join());
        assertTrue(saves.isCurrentSession(session));
        assertFalse(saves.isClosing(session));

        assertEquals(SaveResult.SAVED, saves.submit(
                session, false, false, () -> SaveResult.SAVED, () -> {}).join());
        assertEquals(SaveResult.SAVED, saves.submit(
                session, true, true, () -> SaveResult.SAVED, () -> {}).join());
        assertFalse(saves.hasUnfinishedSession(10));
        assertTrue(saves.isCurrentSession(saves.openSession(10, 20, 101, -1, true)));
    }

    @Test
    void failedPlayerLogoutStillClosesAnExhaustedSession() {
        CharacterSaveService saves = new CharacterSaveService(Runnable::run, (task, delay) -> {}, () -> 1, () -> 1);
        var session = saves.openSession(10, 20, 100, 1);

        assertEquals(SaveResult.DISCARDED, saves.submit(
                session, true, true, () -> SaveResult.FAILED, () -> {}).join());
        assertFalse(saves.hasUnfinishedSession(10));
    }
}
