package org.gms.server;

import org.gms.client.Character;
import org.gms.client.Client;
import org.gms.client.processor.npc.DueyProcessor;
import org.gms.config.GameConfig;
import org.gms.dao.entity.FamelogDO;
import org.gms.extension.event.CharacterFameEvent;
import org.gms.extension.runtime.HostHooks;
import org.gms.manager.ServerManager;
import org.gms.net.packet.InPacket;
import org.gms.net.server.Server;
import org.gms.net.server.channel.handlers.GiveFameHandler;
import org.gms.net.server.world.World;
import org.gms.property.ServiceProperty;
import org.gms.server.maps.MapItem;
import org.gms.server.maps.MapleMap;
import org.gms.service.ConfigService;
import org.gms.util.DatabaseConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.context.ApplicationContext;
import org.springframework.context.MessageSource;
import org.springframework.context.support.StaticMessageSource;

import javax.sql.DataSource;
import java.awt.Point;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.List;

import static java.util.concurrent.TimeUnit.DAYS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FamePaymentTest {
    private MockedStatic<ServerManager> host;
    private Character player;
    private Character recipient;

    @BeforeEach
    void setUp() {
        ApplicationContext context = mock(ApplicationContext.class, RETURNS_DEEP_STUBS);
        when(context.getBean(ConfigService.class)).thenReturn(mock(ConfigService.class));
        when(context.getBean(DataSource.class)).thenReturn(mock(DataSource.class, RETURNS_DEEP_STUBS));
        ServiceProperty properties = mock(ServiceProperty.class);
        when(properties.getLanguage()).thenReturn("en-US");
        when(context.getBean(ServiceProperty.class)).thenReturn(properties);
        StaticMessageSource messages = new StaticMessageSource();
        messages.setUseCodeAsDefaultMessage(true);
        when(context.getBean(anyString(), eq(MessageSource.class))).thenReturn(messages);
        host = mockStatic(ServerManager.class);
        host.when(ServerManager::getApplicationContext).thenReturn(context);
        player = mock(Character.class);
        recipient = mock(Character.class);
        when(player.getId()).thenReturn(71);
        when(recipient.getId()).thenReturn(28_200);
        when(recipient.getName()).thenReturn("Buyer");
    }

    @AfterEach
    void close() {
        host.close();
    }

    @Test
    void postsOnlySuccessfulFameChangesAfterRecordingTheGiver() {
        Client client = mock(Client.class);
        MapleMap map = mock(MapleMap.class);
        InPacket packet = mock(InPacket.class);
        when(client.getPlayer()).thenReturn(player);
        when(player.getMap()).thenReturn(map);
        when(player.getLevel()).thenReturn(15);
        when(map.getMapObject(123)).thenReturn(recipient);
        when(packet.readInt()).thenReturn(123);
        when(packet.readByte()).thenReturn((byte) 1, (byte) 1, (byte) 0, (byte) 1);
        when(recipient.gainFame(1, player, 1)).thenReturn(true, false);
        when(recipient.gainFame(-1, player, 0)).thenReturn(true);
        GiveFameHandler handler = new GiveFameHandler();
        try (var hooks = mockStatic(HostHooks.class)) {
            CharacterFameEvent success = new CharacterFameEvent(player, recipient, 1);
            hooks.when(() -> HostHooks.publish(success)).thenAnswer(call -> {
                verify(player).hasGivenFame(recipient);
                return null;
            });
            handler.handlePacket(packet, client);
            handler.handlePacket(packet, client);
            handler.handlePacket(packet, client);
            when(player.isFameTargetOnCooldown(eq(recipient), anyLong())).thenReturn(true, false);
            handler.handlePacket(packet, client);
            when(player.getLastfametime()).thenReturn(System.currentTimeMillis());
            handler.handlePacket(packet, client);
            hooks.verify(() -> HostHooks.publish(success));
            hooks.verify(() -> HostHooks.publish(new CharacterFameEvent(player, recipient, -1)));
            hooks.verifyNoMoreInteractions();
            verify(recipient, times(2)).gainFame(1, player, 1);
        }
    }

    private Character giveFameAndVerifyLog(Character target, int loggedTargetId) throws Exception {
        Character giver = new Character();
        giver.setId(71);
        giver.restoreFameHistory(List.of());
        Connection connection = mock(Connection.class);
        PreparedStatement insert = mock(PreparedStatement.class);
        when(connection.prepareStatement(contains("INSERT INTO famelog"))).thenReturn(insert);
        try (var database = mockStatic(DatabaseConnection.class)) {
            database.when(DatabaseConnection::getConnection).thenReturn(connection);
            giver.hasGivenFame(target);
            verify(insert).setInt(1, 71);
            verify(insert).setInt(2, loggedTargetId);
            verify(insert).executeUpdate();
        }
        return giver;
    }

    @Test
    void temporaryFameLimitSurvivesGiverRelogButDoesNotFollowAReusedId() throws Exception {
        Character bot = new Character();
        bot.setTemporaryId(28_200);
        Character giver = giveFameAndVerifyLog(bot, 0);
        long givenAt = giver.getLastfametime();
        assertTrue(givenAt > 0);
        assertTrue(giver.getLastmonthfameids().isEmpty());
        Character relogged = new Character();
        relogged.setId(71);
        relogged.restoreFameHistory(List.of(
                FamelogDO.builder().characteridTo(0).when(new Timestamp(givenAt)).build()));
        assertEquals(givenAt, relogged.getLastfametime());
        assertTrue(relogged.getLastmonthfameids().isEmpty());

        long fiveDaysLater = givenAt + DAYS.toMillis(5);
        assertTrue(relogged.isFameTargetOnCooldown(bot, fiveDaysLater));
        assertFalse(relogged.isFameTargetOnCooldown(bot, givenAt + DAYS.toMillis(30)));
        Character otherGiver = new Character();
        otherGiver.setId(72);
        assertFalse(otherGiver.isFameTargetOnCooldown(bot, fiveDaysLater));

        Character replacement = new Character();
        replacement.setTemporaryId(bot.getId());
        assertFalse(relogged.isFameTargetOnCooldown(replacement, fiveDaysLater));
        assertFalse(giver.isFameTargetOnCooldown(replacement, fiveDaysLater));
    }

    @Test
    void persistentFameTargetsKeepTheirOwnIdsAlongsideTemporaryHistory() throws Exception {
        Character giver = giveFameAndVerifyLog(recipient, recipient.getId());
        long givenAt = giver.getLastfametime();
        assertTrue(giver.isFameTargetOnCooldown(recipient, givenAt));
        long later = givenAt + DAYS.toMillis(2);
        giver.restoreFameHistory(List.of(
                FamelogDO.builder().characteridTo(0).when(new Timestamp(later)).build(),
                FamelogDO.builder().characteridTo(recipient.getId()).when(new Timestamp(givenAt)).build()));
        Character reloaded = new Character();
        reloaded.setId(recipient.getId());
        assertEquals(later, giver.getLastfametime());
        assertTrue(giver.isFameTargetOnCooldown(reloaded, later + DAYS.toMillis(2)));
    }

    @Test
    void onlyTheDesignatedPlayerCanPickUpTheFullBagEvenAfterPartyChanges() {
        Character teammate = mock(Character.class);
        when(teammate.getId()).thenReturn(72);
        when(teammate.isPartyMember(71)).thenReturn(true);
        when(teammate.getPartyId()).thenReturn(10);
        when(player.getPartyId()).thenReturn(10);
        Point pos = new Point(80, 60);
        try (var servers = mockStatic(Server.class);
             var config = mockStatic(GameConfig.class);
             var items = mockStatic(ItemInformationProvider.class)) {
            Server server = mock(Server.class);
            servers.when(Server::getInstance).thenReturn(server);
            config.when(() -> GameConfig.getServerInt("item_limit_on_map")).thenReturn(100);
            MapleMap map = spy(new MapleMap(100_000_000, 0, 1, 100_000_000, 1));
            doReturn(pos).when(map).calcDropPos(pos, pos);
            MapItem bag = map.spawnOwnerOnlyMesoDrop(recipient, player, 120_000, pos);
            assertSame(bag, map.getMapObject(bag.getObjectId()));
            map.updatePlayerItemDropsToParty(10, 71, List.of(teammate), null);
            bag.lockItem();
            try {
                assertTrue(bag.hasExpiredOwnershipTime());
                assertFalse(bag.isFFADrop());
                assertEquals(71, bag.getClientsideOwnerId());
                assertFalse(bag.hasClientsideOwnership(teammate));
                assertFalse(bag.canBePickedBy(teammate));
                assertTrue(bag.canBePickedBy(player));
            } finally {
                bag.unlockItem();
            }
            when(player.getMap()).thenReturn(map);
            when(player.needQuestItem(-1, 120_000)).thenReturn(true);
            when(player.canHoldMeso(120_000)).thenReturn(false, true);
            doCallRealMethod().when(player).pickupItem(bag, -1);
            player.pickupItem(bag, -1);
            assertFalse(bag.isPickedUp());
            player.pickupItem(bag, -1);
            assertTrue(bag.isPickedUp());
            verify(player).gainMeso(120_000, true, true, false);
            verify(player, never()).getPartyMembersOnSameMap();
        }
    }

    @Test
    void firstConfirmationDoesNotSettleAndCancelRefundsOnlyActualWalletDebits() {
        Trade real = new Trade((byte) 0, player);
        Trade virtual = new Trade((byte) 1, recipient);
        real.setPartner(virtual);
        virtual.setPartner(real);
        when(player.getTrade()).thenReturn(real);
        when(recipient.getTrade()).thenReturn(virtual);
        when(player.getMeso()).thenReturn(1_000);
        try (var config = mockStatic(GameConfig.class);
             var hooks = mockStatic(HostHooks.class)) {
            real.setMeso(100);
            real.setMeso(150);
            virtual.setMesoBot(120_000);
            assertFalse(Trade.tryCompleteTrade(player));
            Trade.cancelTrade(recipient, Trade.TradeResult.PARTNER_CANCEL);
            verify(player).gainMeso(-100, false, true, false);
            verify(player).gainMeso(-150, false, true, false);
            verify(player).gainMeso(250, false, true, false);
            verify(recipient, never()).gainMeso(anyInt(), anyBoolean(), anyBoolean(), anyBoolean());
            verify(player).setTrade(null);
            verify(recipient).setTrade(null);
        }
    }

    @Test
    void mailsOnlyMesosToTheCharacterIdAfterBothStandardFees() throws Exception {
        World world = mock(World.class, RETURNS_DEEP_STUBS);
        when(recipient.getWorldServer()).thenReturn(world);
        when(world.getPlayerStorage().getCharacterById(71)).thenReturn(null);
        Connection connection = mock(Connection.class);
        PreparedStatement insert = mock(PreparedStatement.class);
        when(connection.prepareStatement(contains("dueypackages"), eq(Statement.NO_GENERATED_KEYS))).thenReturn(insert);
        when(insert.executeUpdate()).thenReturn(1, 0);
        try (var database = mockStatic(DatabaseConnection.class)) {
            database.when(DatabaseConnection::getConnection).thenReturn(connection);
            assertTrue(DueyProcessor.sendMesoPayment(recipient, 71, 120_000));
            verify(insert).setInt(1, 71);
            verify(insert).setString(2, "Buyer");
            verify(insert).setInt(3, 114_040);
            verify(insert).setInt(6, 0);
            verify(insert, never()).getGeneratedKeys();
            assertFalse(DueyProcessor.sendMesoPayment(recipient, 71, 80_000));
            verify(insert).setInt(3, 75_000);
        }
    }
}
