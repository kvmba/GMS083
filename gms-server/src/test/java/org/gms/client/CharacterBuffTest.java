package org.gms.client;

import org.gms.config.GameConfig;
import org.gms.constants.id.ItemId;
import org.gms.constants.skills.Fighter;
import org.gms.manager.ServerManager;
import org.gms.net.opcodes.SendOpcode;
import org.gms.net.server.Server;
import org.gms.property.ServiceProperty;
import org.gms.provider.DataProviderFactory;
import org.gms.provider.wz.WZFiles;
import org.gms.server.StatEffect;
import org.gms.server.TimerManager;
import org.gms.server.maps.MapleMap;
import org.gms.service.ConfigService;
import org.gms.util.PacketCreator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationContext;
import org.springframework.context.MessageSource;
import org.springframework.context.support.StaticMessageSource;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CharacterBuffTest {
    @BeforeAll
    static void setUpContext() {
        var context = mock(ApplicationContext.class);
        var properties = mock(ServiceProperty.class);
        when(properties.getLanguage()).thenReturn("zh-CN");
        when(context.getBean(ServiceProperty.class)).thenReturn(properties);
        when(context.getBean(ConfigService.class)).thenReturn(mock(ConfigService.class));
        var messages = new StaticMessageSource();
        messages.setUseCodeAsDefaultMessage(true);
        when(context.getBean("messageSource", MessageSource.class)).thenReturn(messages);
        when(context.getBean("logSource", MessageSource.class)).thenReturn(messages);
        when(context.getBean("exceptionSource", MessageSource.class)).thenReturn(messages);
        new ServerManager().setApplicationContext(context);
    }

    @ParameterizedTest
    @CsvSource({"2022585, -1, 200", "2022586, -2, 300", "2022587, -3, 400", "2022588, -4, 500"})
    void blessingPacketSendsAttackSpeedBeforeDamage(int itemId, int booster, int berserk) {
        StatEffect effect = blessing(itemId);
        var packet = PacketCreator.giveBuff(effect.getBuffSourceId(), effect.getDuration(), effect.getStatups());
        var data = ByteBuffer.wrap(packet.getBytes()).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(SendOpcode.GIVE_BUFF.getValue(), data.getShort());
        assertEquals(BuffStat.BERSERK.getValue(), data.getLong());
        assertEquals(BuffStat.BOOSTER.getValue(), data.getLong());
        assertEquals(booster, data.getShort());
        assertEquals(-itemId, data.getInt());
        assertEquals(effect.getDuration(), data.getInt());
        assertEquals(berserk, data.getShort());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void replacingBlessingCancelsOnlyStatsTheNewBuffDoesNotReplace(boolean mostSignificantBuff) {
        var client = mock(Client.class);
        var server = mock(Server.class);
        when(server.getCurrentTime()).thenReturn(10_000L);
        try (var config = mockStatic(GameConfig.class); var clock = mockStatic(Server.class)) {
            clock.when(Server::getInstance).thenReturn(server);
            config.when(() -> GameConfig.getServerBoolean("use_buff_most_significant"))
                    .thenReturn(mostSignificantBuff);
            Character player = createPlayer(client);

            assertTrue(blessing(ItemId.PHARAOHS_BLESSING_1).applyTo(player));
            clearInvocations(client);

            assertTrue(blessing(ItemId.PHARAOHS_BLESSING_2).applyTo(player));
            assertEquals(ItemId.PHARAOHS_BLESSING_2, player.getBuffSource(BuffStat.BERSERK));
            assertEquals(ItemId.PHARAOHS_BLESSING_2, player.getBuffSource(BuffStat.BOOSTER));
            verify(client, never()).sendPacket(argThat(packet -> ByteBuffer.wrap(packet.getBytes())
                    .order(ByteOrder.LITTLE_ENDIAN).getShort() == SendOpcode.CANCEL_BUFF.getValue()));
            clearInvocations(client);

            var boosterData = DataProviderFactory.getDataProvider(WZFiles.SKILL)
                    .getData("110.img").getChildByPath("skill/1101004/level/1");
            StatEffect booster = StatEffect.loadSkillEffectFromData(boosterData, Fighter.SWORD_BOOSTER, true);
            assertTrue(booster.applyTo(player));

            assertNull(player.getBuffedValue(BuffStat.BERSERK));
            assertEquals(Fighter.SWORD_BOOSTER, player.getBuffSource(BuffStat.BOOSTER));
            verify(client).sendPacket(PacketCreator.cancelBuff(List.of(BuffStat.BERSERK)));
        }
    }

    @Test
    void untouchedBlessingSendsBothCancelStatsAtItsDeadline() {
        var client = mock(Client.class);
        var server = mock(Server.class);
        var timer = mock(TimerManager.class);
        long start = 10_000L;
        when(server.getCurrentTime()).thenReturn(start);
        try (var config = mockStatic(GameConfig.class); var clock = mockStatic(Server.class);
             var timers = mockStatic(TimerManager.class)) {
            clock.when(Server::getInstance).thenReturn(server);
            timers.when(TimerManager::getInstance).thenReturn(timer);
            Character player = createPlayer(client);
            StatEffect blessing = blessing(ItemId.PHARAOHS_BLESSING_1);
            assertTrue(blessing.applyTo(player));
            player.buffExpireTask();
            var task = ArgumentCaptor.forClass(Runnable.class);
            verify(timer).register(task.capture(), eq(1_500L));

            when(server.getCurrentTime()).thenReturn(start + blessing.getDuration());
            task.getValue().run();

            assertNull(player.getBuffedValue(BuffStat.BERSERK));
            assertNull(player.getBuffedValue(BuffStat.BOOSTER));
            verify(client).sendPacket(PacketCreator.cancelBuff(List.of(BuffStat.BERSERK, BuffStat.BOOSTER)));
        }
    }

    private static Character createPlayer(Client client) {
        Character player = Character.getDefault(client);
        player.setMap(mock(MapleMap.class));
        player.setJob(Job.FIGHTER);
        player.setMaxMp(100);
        player.reapplyLocalStats();
        player.setMp(100);
        return player;
    }

    private static StatEffect blessing(int itemId) {
        var data = DataProviderFactory.getDataProvider(WZFiles.ITEM)
                .getData("Consume/0202.img").getChildByPath("0" + itemId + "/spec");
        return StatEffect.loadItemEffectFromData(data, itemId);
    }
}
