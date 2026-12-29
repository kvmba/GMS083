package org.gms.util;

import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import io.netty.buffer.Unpooled;
import org.gms.client.Character;
import org.gms.client.Client;
import org.gms.client.Ring;
import org.gms.client.command.commands.gm2.SetSlotCommand;
import org.gms.client.inventory.Equip;
import org.gms.client.inventory.Inventory;
import org.gms.client.inventory.InventoryType;
import org.gms.client.inventory.Item;
import org.gms.client.inventory.ItemFactory;
import org.gms.client.inventory.MerchantStorage;
import org.gms.client.inventory.manipulator.InventoryManipulator;
import org.gms.client.snapshot.CharacterSnapshot;
import org.gms.config.GameConfig;
import org.gms.dao.entity.CharactersDO;
import org.gms.dao.entity.GameConfigDO;
import org.gms.dao.entity.ModifiedCashItemDO;
import org.gms.dao.mapper.InventoryitemsMapper;
import org.gms.manager.ServerManager;
import org.gms.net.opcodes.SendOpcode;
import org.gms.net.packet.ByteBufInPacket;
import org.gms.net.packet.OutPacket;
import org.gms.net.packet.Packet;
import org.gms.net.server.Server;
import org.gms.net.server.channel.handlers.CashOperationHandler;
import org.gms.net.server.channel.handlers.PlayerLoggedinHandler;
import org.gms.net.server.channel.handlers.RingActionHandler;
import org.gms.net.server.coordinator.session.SessionCoordinator;
import org.gms.property.ServiceProperty;
import org.gms.server.CashShop;
import org.gms.server.ItemInformationProvider;
import org.gms.server.quest.medal.OutstandingCitizenMedal;
import org.gms.service.CharacterSnapshotService;
import org.gms.service.ConfigService;
import org.gms.service.InventoryService;
import org.gms.service.NoteService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;
import org.springframework.context.ApplicationContext;
import org.springframework.context.MessageSource;

import javax.sql.DataSource;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class InventoryExpansionTest {
    @BeforeAll
    static void bootHostContext() throws SQLException {
        ApplicationContext context = mock(ApplicationContext.class, RETURNS_DEEP_STUBS);
        ServiceProperty properties = mock(ServiceProperty.class);
        when(properties.getLanguage()).thenReturn("zh-CN");
        when(context.getBean(ServiceProperty.class)).thenReturn(properties);
        ConfigService config = mock(ConfigService.class);
        when(config.loadGameConfigs()).thenReturn(List.of());
        when(context.getBean(ConfigService.class)).thenReturn(config);
        MessageSource messages = mock(MessageSource.class);
        when(messages.getMessage(anyString(), any(Object[].class), any(Locale.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(context.getBean(anyString(), eq(MessageSource.class))).thenReturn(messages);
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenReturn(mock(Connection.class, RETURNS_DEEP_STUBS));
        when(context.getBean(DataSource.class)).thenReturn(dataSource);
        new ServerManager().setApplicationContext(context);
    }

    private static GameConfigDO config(boolean enabled) {
        return GameConfigDO.builder().configType("server").configSubType("Game Mechanics")
                .configCode("use_inventory_120_slots").configClazz("java.lang.Boolean")
                .configValue(Boolean.toString(enabled)).build();
    }

    @AfterEach
    void clearConfig() {
        GameConfig.remove(config(false));
    }

    @Test
    void missingConfigKeepsTheOriginalLayout() {
        Character player = new Character();
        assertEquals(96, player.getSlots(5));
        assertEquals(24, player.getSlots(1));
        assertFalse(player.canGainSlots(1, 76));
        assertArrayEquals(new byte[]{2, 16, 96}, PacketCreator.inventorySlotLimit(player).getBytes());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlyCashStartsFullAndStandardTabsGrowIndependently(boolean expanded) {
        GameConfig.add(config(expanded));
        byte limit = (byte) (expanded ? 120 : 96);
        Character player = new Character();
        assertEquals(limit, player.getSlots(5));
        assertArrayEquals(new byte[]{2, 16, limit}, PacketCreator.inventorySlotLimit(player).getBytes());
        assertFalse(player.canGainSlots(5, 4));
        for (int type = 1; type <= 4; type++) {
            assertEquals(24, player.getSlots(type));
            Inventory tab = player.getInventory(InventoryType.getByType((byte) type));
            assertEquals(limit, tab.gainSlots(limit - 24));
            assertEquals(-1, tab.gainSlots(4));
            assertEquals(limit, player.getSlots(type));
        }
        Inventory cash = player.getInventory(InventoryType.CASH);
        for (int slot = 1; slot <= limit; slot++) {
            assertEquals(slot, cash.addItem(new Item(5_010_000, (short) 0, (short) 1)));
        }
        assertEquals(-1, cash.getNextFreeSlot());
        assertArrayEquals(new byte[]{0x1e, 0, 1, limit}, PacketCreator.updateInventorySlotLimit(1, limit).getBytes());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void loginAndQueuedSavesUseTheSameLimitEvenAfterAConfigChange(boolean expanded) throws Exception {
        GameConfig.add(config(expanded));
        Character player = Character.getDefault(mock(Client.class));
        player.getInventory(InventoryType.EQUIP).setSlotLimit(120);
        player.getInventory(InventoryType.USE).setSlotLimit(100);
        player.getInventory(InventoryType.SETUP).setSlotLimit(40);
        player.getInventory(InventoryType.ETC).setSlotLimit(116);
        GameConfig.update(config(!expanded));
        byte limit = (byte) (expanded ? 120 : 96);
        assertEquals(limit, player.getInventorySlotLimit());
        assertEquals(expanded ? 96 : 120, new Character().getInventorySlotLimit());
        assertFalse(player.canGainSlots(1, 4));
        assertEquals(expanded, player.canGainSlots(2, 4));
        assertEquals(44, player.getInventory(InventoryType.SETUP).gainSlots(4));
        var encoder = PacketCreator.class.getDeclaredMethod("addInventoryInfo", OutPacket.class, Character.class);
        encoder.setAccessible(true);
        OutPacket out = OutPacket.create(SendOpcode.SET_FIELD);
        encoder.invoke(null, out, player);
        assertArrayEquals(expanded ? new byte[]{120, 100, 44, 116, 120} : new byte[]{96, 96, 44, 96, 96},
                Arrays.copyOfRange(out.getBytes(), 2, 7));

        var capture = Character.class.getDeclaredMethod("captureSaveSnapshot");
        capture.setAccessible(true);
        CharacterSnapshot snapshot = (CharacterSnapshot) capture.invoke(player);
        assertEquals(limit, snapshot.stats.equipslots);
        assertEquals(expanded ? 100 : 96, snapshot.stats.useslots);
        assertEquals(44, snapshot.stats.setupslots);
        assertEquals(expanded ? 116 : 96, snapshot.stats.etcslots);
        CharactersDO stored = Character.toCharactersDO(player);
        assertEquals(snapshot.stats.equipslots, stored.getEquipslots());
        assertEquals(snapshot.stats.useslots, stored.getUseslots());
        assertEquals(snapshot.stats.setupslots, stored.getSetupslots());
        assertEquals(snapshot.stats.etcslots, stored.getEtcslots());
        Connection db = mock(Connection.class, RETURNS_DEEP_STUBS);
        PreparedStatement delete = mock(PreparedStatement.class);
        when(db.prepareStatement(startsWith("UPDATE characters")).executeUpdate()).thenReturn(1);
        when(db.prepareStatement(startsWith("DELETE `inventoryitems`, `inventoryequipment`"))).thenReturn(delete);
        CharacterSnapshotService.save(db, snapshot);
        verify(delete).setInt(1, ItemFactory.INVENTORY.getValue());
        verify(delete, never()).setInt(eq(3), anyInt());
        verify(delete).executeUpdate();
    }

    @ParameterizedTest
    @CsvSource({"false,120,96,true", "false,96,97,true", "false,100,120,true", "false,96,96,false",
            "false,24,96,false", "true,120,120,false"})
    void loginDetectsExcessCapacityAndCashOnlyOverflow(boolean enabled, int owned, int cashSlot, boolean trim) {
        GameConfig.add(config(enabled));
        Character player = new Character();
        player.setId(71);
        CharactersDO stored = CharactersDO.builder().equipslots(owned).useslots(24).setupslots(40).etcslots(96).build();
        InventoryitemsMapper mapper = mock(InventoryitemsMapper.class);
        Row cash = inventoryRow(InventoryType.CASH, 5_010_000, cashSlot);
        Row worn = inventoryRow(InventoryType.EQUIPPED, 1_000_000, -101);
        worn.put("inventoryequipmentid", 1L);
        worn.put("ringid", -1);
        when(mapper.selectListByQueryAs(any(QueryWrapper.class), eq(Row.class))).thenReturn(List.of(cash, worn));
        InventoryService service = new InventoryService(mapper, null, null, null, null);
        assertEquals(trim, service.loadCharacterInventory(player, stored));
        assertEquals(enabled ? owned : Math.min(owned, 96), player.getSlots(1));
        assertEquals(24, player.getSlots(2));
        assertEquals(40, player.getSlots(3));
        assertEquals(96, player.getSlots(4));
        assertNotNull(player.getInventory(InventoryType.EQUIPPED).getItem((short) -101));
        assertEquals(enabled || cashSlot <= 96, player.getInventory(InventoryType.CASH).getItem((short) cashSlot) != null);
        ArgumentCaptor<QueryWrapper> query = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(mapper).selectListByQueryAs(query.capture(), eq(Row.class));
        verifyNoMoreInteractions(mapper);
        String sql = query.getValue().toSQL().replace("`", "").toLowerCase(Locale.ROOT);
        assertTrue(sql.contains("characterid = 71"), sql);
        assertTrue(sql.contains("type = " + ItemFactory.INVENTORY.getValue()), sql);
        assertFalse(sql.contains("position <="), sql);
    }

    private static Row inventoryRow(InventoryType type, int itemId, int position) {
        Row row = new Row();
        row.put("inventorytype", type.getType());
        row.put("itemid", itemId);
        row.put("position", position);
        row.put("quantity", 1);
        row.put("petid", -1);
        row.put("flag", 0);
        row.put("expiration", -1L);
        return row;
    }

    @Test
    void failedTrimDoesNotBindTheReducedInventoryForDisconnectSave() {
        Client client = mock(Client.class);
        Character player = mock(Character.class);
        Server host = mock(Server.class, RETURNS_DEEP_STUBS);
        SessionCoordinator sessions = mock(SessionCoordinator.class, RETURNS_DEEP_STUBS);
        when(client.tryacquireClient()).thenReturn(true);
        when(client.getLoginState()).thenReturn(Client.LOGIN_SERVER_TRANSITION);
        when(client.getAccID()).thenReturn(33);
        when(player.getAccountId()).thenReturn(33);
        when(host.validateCharacteridInTransition(client, 71)).thenReturn(true);
        when(host.getWorld(0).getPlayerStorage().getCharacterById(71)).thenReturn(null);
        doThrow(new IllegalStateException("trim rolled back")).when(player).persistInventoryTrim();
        when(client.updateLoginState(Client.LOGIN_LOGGEDIN)).thenReturn(true);
        var request = Unpooled.buffer().writeIntLE(71);
        try (var servers = mockStatic(Server.class); var coordinator = mockStatic(SessionCoordinator.class);
             var characters = mockStatic(Character.class)) {
            servers.when(Server::getInstance).thenReturn(host);
            coordinator.when(SessionCoordinator::getInstance).thenReturn(sessions);
            characters.when(() -> Character.loadCharFromDB(71, client, true)).thenReturn(player);
            new PlayerLoggedinHandler(mock(NoteService.class)).handlePacket(new ByteBufInPacket(request), client);
        } finally {
            request.release();
        }
        var order = inOrder(client, player);
        order.verify(client).updateLoginState(Client.LOGIN_LOGGEDIN);
        order.verify(player).persistInventoryTrim();
        order.verify(client).disconnect(true, false);
        verify(client, never()).setPlayer(player);
    }

    @Test
    void divorceCompletesWhenTheOnlinePartnersRingWasDiscarded() {
        Character player = mock(Character.class, RETURNS_DEEP_STUBS);
        Character partner = mock(Character.class);
        when(player.getPartnerId()).thenReturn(72);
        when(player.getClient().getWorldServer().getPlayerStorage().getCharacterById(72)).thenReturn(partner);
        Equip ring = new Equip(1_112_803, (short) 1);
        ring.setRingId(333);
        when(player.getMarriageRing().getItemId()).thenReturn(ring.getItemId());
        when(player.getInventory(InventoryType.EQUIP).findById(ring.getItemId())).thenReturn(ring);
        try (var rings = mockStatic(Ring.class); var names = mockStatic(Character.class);
             var medals = mockStatic(OutstandingCitizenMedal.class)) {
            RingActionHandler.breakMarriageRing(player, ring.getItemId());
        }
        verify(partner).setPartnerId(-1);
        verify(player).setPartnerId(-1);
        assertEquals(-1, ring.getRingId());
    }

    @Test
    void merchantSaveReplacesOnlyTheTradedTab() throws SQLException {
        Character player = new Character();
        Inventory inventory = player.getInventory(InventoryType.USE);
        Connection db = mock(Connection.class, RETURNS_DEEP_STUBS);
        PreparedStatement delete = mock(PreparedStatement.class);
        when(db.prepareStatement(endsWith("`characterid` = ? AND inventorytype IN (2)"))).thenReturn(delete);
        try (var connections = mockStatic(DatabaseConnection.class)) {
            connections.when(DatabaseConnection::getConnection).thenReturn(db);
            try (MerchantStorage storage = new MerchantStorage()) {
                storage.saveInventory(player, List.of(inventory), Map.of(), List.of());
                storage.commit();
            }
        }
        verify(delete).setInt(1, ItemFactory.INVENTORY.getValue());
        verify(delete).executeUpdate();
    }

    @Test
    void setSlotCommandDoesNotPartiallyResizeOverOccupiedSlots() {
        Client client = mock(Client.class);
        Character player = spy(new Character());
        when(client.getPlayer()).thenReturn(player);
        doNothing().when(player).yellowMessage(anyString());
        Inventory etc = player.getInventory(InventoryType.ETC);
        etc.setSlotLimit(96);
        etc.addItemFromDB(new Item(4_000_000, (short) 96, (short) 1));
        var command = new SetSlotCommand();
        command.execute(client, new String[]{"120"});
        command.execute(client, new String[]{"48"});
        verify(player, never()).gainSlots(anyInt(), anyInt(), anyBoolean());
        String failure = I18nUtil.getMessage("SetSlotCommand.message4", (byte) 96);
        verify(player, times(2)).yellowMessage(failure);
        assertEquals(96, etc.getSlotLimit());
    }

    @Test
    void trimmedCapacityDoesNotBlockFurtherResizingAndOccupiedSlotsRemainProtected() {
        Character player = new Character();
        Inventory tab = player.getInventory(InventoryType.USE);
        tab.setSlotLimit(120);
        assertEquals(96, tab.getSlotLimit());
        assertEquals(92, tab.gainSlots(-4));
        assertEquals(96, tab.gainSlots(4));
        Inventory other = player.getInventory(InventoryType.ETC);
        Item item = new Item(4_000_000, (short) 21, (short) 1);
        other.addItemFromDB(item);
        assertEquals(-1, other.gainSlots(-4));
        assertThrows(IllegalArgumentException.class, () -> other.setSlotLimit(20));
        assertSame(item, other.getItem((short) 21));
        other.removeSlot((short) 21);
        assertEquals(20, other.gainSlots(-4));
    }

    @ParameterizedTest
    @CsvSource({"1,1", "97,97", "100,100", "101,101", "120,120", "-1,1", "-101,1", "-120,20"})
    void onlyWornEquipmentUsesTheCashPositionOffset(short position, int encoded) {
        ItemInformationProvider items = mock(ItemInformationProvider.class);
        when(items.isCash(anyInt())).thenReturn(true);
        try (var catalog = mockStatic(ItemInformationProvider.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            OutPacket out = OutPacket.create(SendOpcode.SET_FIELD);
            PacketCreator.addItemInfo(out, new Equip(1_000_000, position), false);
            assertEquals(encoded, ByteBuffer.wrap(out.getBytes()).order(ByteOrder.LITTLE_ENDIAN).getShort(2));
        }
    }

    @Test
    void moveReachesTheLastSlotAndRejectsLockedDestinations() {
        GameConfig.add(config(true));
        Client client = mock(Client.class);
        Character player = new Character();
        when(client.getPlayer()).thenReturn(player);
        Inventory inventory = player.getInventory(InventoryType.USE);
        inventory.setSlotLimit(96);
        Item potion = new Item(2_000_000, (short) 1, (short) 1);
        inventory.addItemFromDB(potion);
        InventoryManipulator.move(client, InventoryType.USE, (short) 1, (short) 97);
        InventoryManipulator.move(client, InventoryType.USE, (short) 97, (short) 1);
        assertSame(potion, inventory.getItem((short) 1));
        assertEquals(120, inventory.gainSlots(24));
        try (var catalog = mockStatic(ItemInformationProvider.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(mock(ItemInformationProvider.class));
            InventoryManipulator.move(client, InventoryType.USE, (short) 1, (short) 120);
        }
        assertNull(inventory.getItem((short) 1));
        assertSame(potion, inventory.getItem((short) 120));
        InventoryManipulator.move(client, InventoryType.USE, (short) 120, (short) 121);
        assertSame(potion, inventory.getItem((short) 120));
        verify(client, times(4)).sendPacket(any(Packet.class));
    }

    @Test
    void unequipRejectsTheFirstLockedSlot() {
        Client client = mock(Client.class);
        Character player = new Character();
        when(client.getPlayer()).thenReturn(player);
        player.getInventory(InventoryType.EQUIP).setSlotLimit(96);
        Inventory worn = player.getInventory(InventoryType.EQUIPPED);
        Equip hat = mock(Equip.class);
        when(hat.getPosition()).thenReturn((short) -1);
        worn.addItemFromDB(hat);
        InventoryManipulator.unequip(client, (short) -1, (short) 97);
        assertSame(hat, worn.getItem((short) -1));
        assertNull(player.getInventory(InventoryType.EQUIP).getItem((short) 97));
        verify(client).sendPacket(any(Packet.class));
    }

    @ParameterizedTest
    @CsvSource({"96,0,92,4000,96", "96,0,96,4000,96", "96,1,88,6800,96", "96,1,92,6800,92", "96,1,96,6800,96",
            "120,0,96,4000,100", "120,0,116,4000,120", "120,0,116,3999,116", "120,0,120,4000,120",
            "120,1,96,6800,104", "120,1,112,6800,120", "120,1,112,6799,112", "120,1,116,6800,116", "120,1,120,6800,120"})
    void expansionChargesOnlyCompletePurchases(byte limit, int mode, byte owned, int balance, int expected) {
        Client client = mock(Client.class);
        Character player = mock(Character.class);
        CashShop shop = mock(CashShop.class);
        Inventory inventory = spy(new Inventory(player, InventoryType.USE, owned));
        when(client.getPlayer()).thenReturn(player);
        when(client.tryacquireClient()).thenReturn(true);
        when(player.getCashShop()).thenReturn(shop);
        when(player.getInventorySlotLimit()).thenReturn(limit);
        when(player.getInventory(InventoryType.USE)).thenReturn(inventory);
        when(shop.isOpened()).thenReturn(true);
        when(shop.getCash(1)).thenReturn(balance);
        // captureSaveSnapshot 同步在角色上，发放和扣费都必须持有同一把锁。
        doAnswer(call -> {
            assertTrue(Thread.holdsLock(player));
            return call.callRealMethod();
        }).when(inventory).gainSlots(anyInt());
        Answer<Void> charge = call -> {
            assertTrue(Thread.holdsLock(player));
            assertEquals(expected, inventory.getSlotLimit());
            return null;
        };
        doAnswer(charge).when(shop).gainCash(anyInt(), anyInt());
        doAnswer(charge).when(shop).gainCash(anyInt(), any(ModifiedCashItemDO.class), anyInt());
        doAnswer(call -> {
            assertFalse(Thread.holdsLock(player));
            return null;
        }).when(player).saveCharToDB();
        ModifiedCashItemDO item = ModifiedCashItemDO.builder().sn(50200094).itemId(9112000).price(6800).onSale(1).build();
        var request = Unpooled.buffer().writeByte(6).writeByte(0).writeIntLE(1).writeByte(mode);
        if (mode == 0) {
            request.writeByte(2);
        } else {
            request.writeIntLE(item.getSn());
        }
        try (var factory = mockStatic(CashShop.CashItemFactory.class); var catalog = mockStatic(ItemInformationProvider.class)) {
            factory.when(() -> CashShop.CashItemFactory.getItem(item.getSn())).thenReturn(item);
            catalog.when(ItemInformationProvider::getInstance).thenReturn(mock(ItemInformationProvider.class));
            new CashOperationHandler(mock(NoteService.class)).handlePacket(new ByteBufInPacket(request), client);
        } finally {
            request.release();
        }
        assertEquals(expected, inventory.getSlotLimit());
        if (expected == owned) {
            verify(shop, never()).gainCash(anyInt(), anyInt());
            verify(shop, never()).gainCash(anyInt(), any(ModifiedCashItemDO.class), anyInt());
            verify(player, never()).saveCharToDB();
            verify(client).enableCSActions();
            return;
        }
        var order = inOrder(shop, player);
        if (mode == 0) {
            order.verify(shop).gainCash(1, -4000);
        } else {
            order.verify(shop).gainCash(1, item, 0);
        }
        order.verify(player).saveCharToDB();
        ArgumentCaptor<Packet> sent = ArgumentCaptor.forClass(Packet.class);
        verify(client, times(2)).sendPacket(sent.capture());
        assertArrayEquals(new byte[]{0x45, 1, 0x60, 2, (byte) expected, 0}, sent.getAllValues().getFirst().getBytes());
    }
}
