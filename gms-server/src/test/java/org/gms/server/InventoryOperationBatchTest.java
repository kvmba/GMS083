package org.gms.server;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.DefaultEventLoop;
import io.netty.channel.local.LocalChannel;
import org.gms.client.Character;
import org.gms.client.Client;
import org.gms.client.Skill;
import org.gms.client.autoban.AutobanManager;
import org.gms.client.inventory.Inventory;
import org.gms.client.inventory.InventoryType;
import org.gms.client.inventory.Item;
import org.gms.client.inventory.MerchantStorage;
import org.gms.client.inventory.ModifyInventory;
import org.gms.client.inventory.manipulator.InventoryManipulator;
import org.gms.client.inventory.manipulator.MerchantDelivery;
import org.gms.client.processor.npc.FredrickProcessor;
import org.gms.config.GameConfig;
import org.gms.manager.ServerManager;
import org.gms.model.dto.InventorySearchRtnDTO;
import org.gms.model.pojo.SkillEntry;
import org.gms.net.opcodes.SendOpcode;
import org.gms.net.packet.InPacket;
import org.gms.net.packet.Packet;
import org.gms.net.server.PlayerStorage;
import org.gms.net.server.Server;
import org.gms.net.server.channel.Channel;
import org.gms.net.server.channel.handlers.InventoryMergeHandler;
import org.gms.net.server.channel.handlers.PlayerInteractionHandler;
import org.gms.net.server.services.task.world.CharacterSaveService;
import org.gms.net.server.world.World;
import org.gms.property.ServiceProperty;
import org.gms.provider.Data;
import org.gms.server.maps.HiredMerchant;
import org.gms.server.maps.MapleMap;
import org.gms.server.maps.PlayerShop;
import org.gms.server.maps.PlayerShopItem;
import org.gms.server.quest.Quest;
import org.gms.server.quest.actions.ItemAction;
import org.gms.service.ConfigService;
import org.gms.service.InventoryService;
import org.gms.util.InventoryOperationBatch;
import org.gms.util.PacketCreator;
import org.gms.util.Pair;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationContext;
import org.springframework.context.MessageSource;

import javax.sql.DataSource;
import java.awt.Point;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class InventoryOperationBatchTest {
    private static final int POTION = 2_000_000;
    private static final int OTHER_POTION = 2_000_001;
    private static final int ETC_ITEM = 4_000_000;
    private static final int THROWING_STAR = 2_070_000;
    private static final byte USE = 2;
    private final List<Packet> sent = new ArrayList<>();
    private Client client;
    private Character character;
    private Inventory inventory;
    private ItemInformationProvider items;

    @BeforeAll
    static void bootHostContext() throws Exception {
        ApplicationContext context = mock(ApplicationContext.class, RETURNS_DEEP_STUBS);
        ConfigService config = mock(ConfigService.class);
        when(config.loadGameConfigs()).thenReturn(List.of());
        when(context.getBean(ConfigService.class)).thenReturn(config);
        ServiceProperty properties = mock(ServiceProperty.class);
        when(properties.getLanguage()).thenReturn("zh-CN");
        when(context.getBean(ServiceProperty.class)).thenReturn(properties);
        MessageSource messages = mock(MessageSource.class);
        when(messages.getMessage(anyString(), any(Object[].class), any(Locale.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        for (String name : List.of("messageSource", "logSource", "exceptionSource")) {
            when(context.getBean(name, MessageSource.class)).thenReturn(messages);
        }
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenReturn(mock(Connection.class, RETURNS_DEEP_STUBS));
        when(context.getBean(DataSource.class)).thenReturn(dataSource);
        new ServerManager().setApplicationContext(context);
    }

    @BeforeEach
    void setUp() {
        character = mock(Character.class);
        client = mock(Client.class);
        when(client.getCharacterSaveSession()).thenReturn(CharacterSaveService.getInstance().openSession(80008, 8, 1, 1));
        when(client.getPlayer()).thenReturn(character);
        doAnswer(invocation -> {
            sent.add(invocation.getArgument(0));
            return null;
        }).when(client).sendPacket(any(Packet.class));
        inventory = new Inventory(character, InventoryType.USE, (byte) 8);
        when(character.getInventory(InventoryType.USE)).thenReturn(inventory);
        items = mock(ItemInformationProvider.class);
        when(items.getSlotMax(client, POTION)).thenReturn((short) 10);
    }

    @Test
    void merchantReturnMergesPendingStacksAcrossListingsAndBatchesDifferentInventories() {
        put(POTION, 1, 6);
        Inventory etc = new Inventory(character, InventoryType.ETC, (byte) 1);
        when(character.getInventory(InventoryType.ETC)).thenReturn(etc);
        when(items.getSlotMax(client, ETC_ITEM)).thenReturn((short) 10);
        try (var catalog = mockStatic(ItemInformationProvider.class);
             var delivery = new MerchantDelivery(client)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertTrue(delivery.prepare(List.of(item(ETC_ITEM, 5, 2), item(POTION, 3, 7), item(POTION, 3, 5))));
            assertEquals(6, inventory.countById(POTION));
            assertTrue(sent.isEmpty());
            delivery.deliver();
        }
        assertEquals(18, inventory.countById(POTION));
        assertEquals(2, etc.countById(ETC_ITEM));
        assertEquals(1, sent.size());
        ByteBuffer data = inventoryPacket(0, true, 3);
        assertOperation(data, 1, USE, 1);
        assertEquals(10, data.getShort());
        assertAddition(data, USE, 2, POTION, 8, 0);
        assertAddition(data, (byte) 4, 1, ETC_ITEM, 2, 0);
        assertFalse(data.hasRemaining());
    }

    @Test
    void merchantReturnRejectsTheWholeBatchIfFlagsPreventStacking() {
        inventory.setSlotLimit(1);
        put(POTION, 1, 6);
        Item flagged = item(POTION, 1, 1);
        flagged.setFlag((short) 2);
        try (var catalog = mockStatic(ItemInformationProvider.class);
             var delivery = new MerchantDelivery(client)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertFalse(delivery.prepare(List.of(item(POTION, 1, 2), flagged)));
        }
        assertEquals(6, inventory.countById(POTION));
        assertTrue(sent.isEmpty());
    }

    @Test
    void failedMerchantCommitKeepsWalletAndInventoryUnchanged() throws Exception {
        Character buyer = new Character();
        buyer.setClient(client);
        buyer.setMeso(500);
        when(client.getPlayer()).thenReturn(buyer);
        Inventory use = buyer.getInventory(InventoryType.USE);
        use.addItemFromDB(item(POTION, 1, 6));
        MerchantStorage storage = mock(MerchantStorage.class);
        doThrow(new SQLException("commit failed")).when(storage).commit();
        try (var catalog = mockStatic(ItemInformationProvider.class);
             var delivery = new MerchantDelivery(client)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertTrue(delivery.prepare(List.of(item(POTION, 1, 5))));
            assertFalse(buyer.settleMerchantMeso(-501, storage));
            verifyNoInteractions(storage);
            assertThrows(SQLException.class, () -> buyer.settleMerchantMeso(-500, storage));
        }
        assertEquals(500, buyer.getMeso());
        assertEquals(6, use.countById(POTION));
        assertTrue(sent.isEmpty());
    }

    @Test
    void listingStarsStoresAndRemovesTheWholeStack() throws SQLException {
        put(THROWING_STAR, 1, 500);
        when(character.getPosition()).thenReturn(new Point());
        when(character.getClient()).thenReturn(client);
        when(character.getId()).thenReturn(9);
        when(client.tryacquireClient()).thenReturn(true);
        HiredMerchant merchant = new HiredMerchant(character, "", 5_030_000);
        when(character.getHiredMerchant()).thenReturn(merchant);
        InPacket request = mock(InPacket.class);
        when(request.readByte()).thenReturn((byte) 0x21, USE);
        when(request.readShort()).thenReturn((short) 1, (short) 1, (short) 1);
        when(request.readInt()).thenReturn(100);
        try (var catalog = mockStatic(ItemInformationProvider.class);
             var stores = mockConstruction(MerchantStorage.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            new PlayerInteractionHandler().handlePacket(request, client);
            PlayerShopItem listing = merchant.getItems().getFirst();
            assertEquals(1, listing.getBundles());
            assertEquals(500, listing.getItem().getQuantity());
            var storage = stores.constructed().getFirst();
            var order = inOrder(storage);
            order.verify(storage).saveInventory(eq(character), eq(List.of(inventory)),
                    argThat(q -> q.size() == 1 && q.containsValue((short) 0)), eq(List.of()));
            order.verify(storage).list(9, listing.getItem(), (short) 1);
            order.verify(storage).commit();
        }
        assertNull(inventory.getItem((short) 1));
        assertOperation(inventoryPacket(0, true, 1), 3, USE, 1);
    }

    @Test
    void merchantUpdateKeepsEachVisitorsWalletWhenPacketsAreEncodedLater() {
        HiredMerchant shop = mock(HiredMerchant.class);
        when(character.getMeso()).thenReturn(100);
        when(shop.getItems()).thenReturn(List.of(new PlayerShopItem(item(POTION, 1, 2), (short) 4, 200)));
        PacketCreator.HiredMerchantUpdate update;
        try (var catalog = mockStatic(ItemInformationProvider.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            update = (PacketCreator.HiredMerchantUpdate) PacketCreator.updateHiredMerchant(shop, character);
        }
        Packet other = update.forVisitor(350);
        byte[] original = update.getBytes();
        byte[] expected = original.clone();
        ByteBuffer.wrap(expected).order(ByteOrder.LITTLE_ENDIAN).putInt(3, 350);
        assertArrayEquals(expected, other.getBytes());
        assertEquals(100, ByteBuffer.wrap(original).order(ByteOrder.LITTLE_ENDIAN).getInt(3));
        assertArrayEquals(original, update.getBytes());
    }

    @Test
    void merchantCommitFinishesDeliveryBeforeAnyPacketCanFail() throws SQLException {
        Character buyer = new Character();
        buyer.setClient(client);
        buyer.setId(8);
        buyer.setMeso(300);
        when(client.getPlayer()).thenReturn(buyer);
        when(character.getId()).thenReturn(9);
        when(character.getPosition()).thenReturn(new Point());
        when(character.getClient()).thenReturn(mock(Client.class));
        HiredMerchant merchant = new HiredMerchant(character, "", 5_030_000);
        buyer.setHiredMerchant(merchant);
        PlayerShopItem listing = new PlayerShopItem(item(POTION, 1, 2), (short) 3, 100);
        Server server = mock(Server.class, RETURNS_DEEP_STUBS);
        when(server.getWorld(0).getPlayerStorage().getCharacterById(9)).thenReturn(character);
        var disconnected = new RejectedExecutionException("channel closed");
        doThrow(disconnected).when(client).sendPacket(any(Packet.class));
        try (var servers = mockStatic(Server.class);
             var catalog = mockStatic(ItemInformationProvider.class);
             var stores = mockConstruction(MerchantStorage.class, (storage, context) ->
                     when(storage.credit(9, 100)).thenReturn(OptionalInt.of(100)))) {
            servers.when(Server::getInstance).thenReturn(server);
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertTrue(merchant.listItem(character, item(POTION, 1, 6), listing));
            assertTrue(merchant.setOpen(true));
            assertSame(disconnected, assertThrows(RejectedExecutionException.class,
                    () -> merchant.buy(client, 0, (short) 1)));
            MerchantStorage storage = stores.constructed().getLast();
            var order = inOrder(storage);
            order.verify(storage).saveInventory(eq(buyer), anyList(), anyMap(), anyList());
            order.verify(storage).saveWallet(8, 200);
            order.verify(storage).commit();
        }
        assertEquals(200, buyer.getMeso());
        assertEquals(2, buyer.getInventory(InventoryType.USE).countById(POTION));
        assertEquals(2, listing.getBundles());
        assertEquals(1, merchant.getSold().size());
        verify(character).syncMerchantMeso(100);
    }

    @Test
    void fredrickCommitFinishesDeliveryBeforeAnyPacketCanFail() throws SQLException {
        Character owner = new Character();
        owner.setClient(client);
        owner.setId(8);
        owner.syncMerchantMeso(100);
        when(client.getPlayer()).thenReturn(owner);
        when(client.tryacquireClient()).thenReturn(true);
        when(client.getWorldServer()).thenReturn(mock(World.class));
        var disconnected = new RejectedExecutionException("channel closed");
        doThrow(disconnected).when(client).sendPacket(any(Packet.class));
        try (var catalog = mockStatic(ItemInformationProvider.class);
             var stores = mockConstruction(MerchantStorage.class, (storage, context) -> {
                 when(storage.netBalance(8)).thenReturn(100);
                 when(storage.loadItems(8)).thenReturn(List.of(new Pair<>(item(POTION, 1, 2), InventoryType.USE)));
             })) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertSame(disconnected, assertThrows(RejectedExecutionException.class,
                    () -> new FredrickProcessor(null).fredrickRetrieveItems(client)));
            var order = inOrder(stores.constructed().getFirst());
            order.verify(stores.constructed().getFirst()).finishClaim(8, List.of());
            order.verify(stores.constructed().getFirst()).saveInventory(eq(owner), anyList(), anyMap(), anyList());
            order.verify(stores.constructed().getFirst()).saveWallet(8, 100);
            order.verify(stores.constructed().getFirst()).commit();
        }
        assertEquals(100, owner.getMeso());
        assertEquals(0, owner.getMerchantMeso());
        assertEquals(2, owner.getInventory(InventoryType.USE).countById(POTION));
        verify(client).releaseClient();
    }

    @Test
    void staleMerchantStockDoesNotChargeDeliverOrRecordASale() throws Exception {
        Character buyer = new Character();
        buyer.setClient(client);
        buyer.setId(8);
        buyer.setMeso(300);
        when(client.getPlayer()).thenReturn(buyer);
        when(character.getId()).thenReturn(9);
        when(character.getPosition()).thenReturn(new Point());
        when(character.getClient()).thenReturn(mock(Client.class));
        HiredMerchant merchant = new HiredMerchant(character, "", 5_030_000);
        buyer.setHiredMerchant(merchant);
        PlayerShopItem listing = new PlayerShopItem(item(POTION, 1, 2), (short) 3, 100);
        long key = 5_000_000_001L;
        try (var catalog = mockStatic(ItemInformationProvider.class);
             var stores = mockConstruction(MerchantStorage.class, (storage, context) -> {
                 when(storage.list(9, listing.getItem(), (short) 3)).thenReturn(key);
                 doThrow(new SQLException("stale stock")).when(storage).reduce(9, key, (short) 3, (short) 2, false);
             })) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertTrue(merchant.listItem(character, item(POTION, 1, 6), listing));
            assertTrue(merchant.setOpen(true));
            merchant.buy(client, 0, (short) 1);
            verify(stores.constructed().getFirst()).commit();
            MerchantStorage failed = stores.constructed().getLast();
            verify(failed).reduce(9, key, (short) 3, (short) 2, false);
            verify(failed, never()).commit();
            verify(failed).close();
        }
        assertEquals(300, buyer.getMeso());
        assertEquals(0, buyer.getInventory(InventoryType.USE).countById(POTION));
        assertEquals(3, listing.getBundles());
        assertTrue(merchant.getSold().isEmpty());
        assertEquals(1, sent.size());
        assertArrayEquals(PacketCreator.enableActions().getBytes(), sent.getFirst().getBytes());
    }

    @Test
    void rejectedPlayerShopPacketCannotGiveAwayThePurchase() {
        Character buyer = new Character();
        buyer.setId(8);
        buyer.setClient(client);
        buyer.setMeso(300);
        when(client.getPlayer()).thenReturn(buyer);
        Character seller = new Character();
        seller.setId(9);
        PlayerShop shop = spy(new PlayerShop(seller, "", 5_140_000));
        doReturn(true).when(shop).isVisitor(buyer);
        var listing = new PlayerShopItem(item(POTION, 1, 2), (short) 3, 100);
        assertTrue(shop.addItem(listing));
        shop.setOpen(true);
        doThrow(new RejectedExecutionException()).when(client).sendPacket(any(Packet.class));
        try (var catalog = mockStatic(ItemInformationProvider.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertThrows(RejectedExecutionException.class, () -> shop.buy(client, 0, (short) 1));
        }
        assertEquals(200, buyer.getMeso());
        assertEquals(100, seller.getMeso());
        assertEquals(2, listing.getBundles());
        assertEquals(1, shop.getSold().size());
        assertEquals(2, buyer.getInventory(InventoryType.USE).countById(POTION));
    }

    @Test
    void rejectedPlayerShopOwnerPacketCannotCreditTheSameBotSaleTwice() {
        var seller = new Character();
        seller.setId(8);
        seller.setClient(client);
        var bot = new Character();
        bot.setId(9);
        var shop = new PlayerShop(seller, "", 5_140_000);
        var listing = new PlayerShopItem(item(POTION, 1, 2), (short) 2, 100);
        assertTrue(shop.addItem(listing));
        shop.setOpen(true);
        doThrow(new RejectedExecutionException()).when(client).sendPacket(any(Packet.class));
        assertFalse(shop.botBuy(bot, listing, 0, (short) -1));
        assertThrows(RejectedExecutionException.class, () -> shop.botBuy(bot, listing, 0, (short) 1));
        assertEquals(100, seller.getMeso());
        assertEquals(1, listing.getBundles());
        assertEquals(1, shop.getSold().size());
        assertEquals(0, bot.getMeso());
        assertEquals(0, bot.getInventory(InventoryType.USE).countById(POTION));
    }

    @Test
    void duplicateUniqueCannotBeListedAndLegacyCopiesStayInStorage() throws SQLException {
        int unique = 4_000_422;
        when(items.isPickupRestricted(unique)).thenReturn(true);
        when(items.getSlotMax(client, unique)).thenReturn((short) 1);
        when(client.tryacquireClient()).thenReturn(true);
        when(client.getWorldServer()).thenReturn(mock(World.class));
        Character owner = new Character();
        owner.setClient(client);
        owner.setId(8);
        when(client.getPlayer()).thenReturn(owner);
        HiredMerchant merchant = new HiredMerchant(owner, "", 5_030_000);
        Item first = item(unique, 1, 1);
        Item second = item(unique, 2, 1);
        try (var catalog = mockStatic(ItemInformationProvider.class);
             var stores = mockConstruction(MerchantStorage.class, (storage, context) -> {
                 when(storage.netBalance(8)).thenReturn(100);
                 when(storage.loadItems(8)).thenReturn(List.of(new Pair<>(first, InventoryType.ETC),
                         new Pair<>(second, InventoryType.ETC), new Pair<>(item(POTION, 1, 1), InventoryType.USE)));
             })) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertTrue(merchant.listItem(owner, first, new PlayerShopItem(first.copy(), (short) 1, 1)));
            assertFalse(merchant.listItem(owner, second, new PlayerShopItem(second.copy(), (short) 1, 1)));
            assertEquals(1, stores.constructed().size());
            new FredrickProcessor(null).fredrickRetrieveItems(client);
            verify(stores.constructed().getLast()).finishClaim(8, List.of(second));
        }
        assertEquals(1, owner.getInventory(InventoryType.ETC).countById(unique));
        assertEquals(1, owner.getInventory(InventoryType.USE).countById(POTION));
        assertEquals(100, owner.getMeso());
    }

    @Test
    void rejectedClosePacketStillUnregistersTheMerchant() throws SQLException {
        var server = mock(Server.class, RETURNS_DEEP_STUBS);
        var world = server.getWorld(0);
        when(character.getId()).thenReturn(9);
        when(character.getPosition()).thenReturn(new Point());
        when(character.getClient()).thenReturn(client);
        when(character.getMap()).thenReturn(mock(MapleMap.class));
        doReturn(mock(Channel.class)).when(client).getChannelServer();
        var merchant = new HiredMerchant(character, "", 5_030_000);
        when(character.getHiredMerchant()).thenReturn(merchant);
        try (var servers = mockStatic(Server.class); var catalog = mockStatic(ItemInformationProvider.class);
             var stores = mockConstruction(MerchantStorage.class)) {
            servers.when(Server::getInstance).thenReturn(server);
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertTrue(merchant.listItem(character, item(POTION, 1, 2),
                    new PlayerShopItem(item(POTION, 1, 2), (short) 1, 100)));
            doThrow(new RejectedExecutionException()).when(client).sendPacket(any(Packet.class));
            assertThrows(RejectedExecutionException.class, () -> merchant.closeOwnerMerchant(character));
            verify(stores.constructed().getLast()).commit();
        }
        verify(character).setHasMerchant(false);
        verify(world).unregisterHiredMerchant(merchant);
        assertEquals(2, inventory.countById(POTION));
        assertTrue(merchant.getItems().isEmpty());
    }

    @Test
    void forceCloseStillNotifiesOtherVisitorsAndTheMapAfterARejectedPacket() {
        var server = mock(Server.class, RETURNS_DEEP_STUBS);
        var world = server.getWorld(0);
        when(character.getId()).thenReturn(9);
        when(character.getPosition()).thenReturn(new Point());
        when(character.getClient()).thenReturn(client);
        when(character.getMap()).thenReturn(mock(MapleMap.class));
        var merchant = new HiredMerchant(character, "", 5_030_000);
        when(world.isHiredMerchantRegistered(merchant)).thenReturn(true);
        when(world.getPlayerStorage().getCharacterById(9)).thenReturn(character);
        var first = new Character();
        var second = new Character();
        first.setClient(client);
        first.setName("first");
        second.setClient(mock(Client.class));
        second.setName("second");
        first.setHiredMerchant(merchant);
        second.setHiredMerchant(merchant);
        try (var servers = mockStatic(Server.class); var stores = mockConstruction(MerchantStorage.class)) {
            servers.when(Server::getInstance).thenReturn(server);
            assertTrue(merchant.setOpen(true));
            assertTrue(merchant.addVisitor(first));
            assertTrue(merchant.addVisitor(second));
            clearInvocations(second.getClient(), character.getMap());
            doThrow(new RejectedExecutionException()).when(client).sendPacket(any(Packet.class));
            merchant.forceClose();
            merchant.forceClose();
            assertEquals(1, stores.constructed().size());
        }
        assertNull(first.getHiredMerchant());
        assertNull(second.getHiredMerchant());
        verify(second.getClient()).sendPacket(any(Packet.class));
        verify(character.getMap()).broadcastMessage(any(Packet.class));
        verify(character).setHasMerchant(false);
        verify(world).unregisterHiredMerchant(merchant);
        assertFalse(merchant.isOpen());
    }

    @Test
    void personalShopCloseStillNotifiesOtherVisitorsAndTheMapAfterARejectedPacket() throws ReflectiveOperationException {
        var owner = new Character();
        owner.setName("owner");
        owner.setClient(mock(Client.class));
        var map = new MapleMap(910000001, 0, 1, 910000000, 1);
        owner.setMap(map);
        var shop = new PlayerShop(owner, "", 5_140_000);
        owner.setPlayerShop(shop);
        shop.setOpen(true);
        var first = new Character();
        first.setId(10);
        first.setName("first");
        first.setClient(client);
        when(client.getPlayer()).thenReturn(first);
        var second = new Character();
        second.setId(11);
        second.setName("second");
        second.setClient(mock(Client.class));
        when(second.getClient().getPlayer()).thenReturn(second);
        assertTrue(shop.visitShop(first));
        assertTrue(shop.visitShop(second));
        // 只注入广播接收者，跳过与商店无关的进图流程。
        var players = MapleMap.class.getDeclaredField("networkPlayers");
        players.setAccessible(true);
        @SuppressWarnings("unchecked")
        var recipients = (java.util.Map<Character, Client.FieldRecipient>) players.get(map);
        recipients.put(first, new Client.FieldRecipient(first, map));
        recipients.put(second, new Client.FieldRecipient(second, map));
        clearInvocations(second.getClient());
        doThrow(new RejectedExecutionException()).when(client).sendPacket(any(Packet.class));
        shop.closeShop();
        assertNull(owner.getPlayerShop());
        assertNull(first.getPlayerShop());
        assertNull(second.getPlayerShop());
        var packets = ArgumentCaptor.forClass(Packet.class);
        verify(second.getClient(), times(2)).sendPacket(packets.capture());
        assertArrayEquals(PacketCreator.getPlayerShopRemoveVisitor(2, PacketCreator.PLAYER_SHOP_LEAVE_HOST_OUT).getBytes(),
                packets.getAllValues().getFirst().getBytes());
        assertArrayEquals(PacketCreator.removePlayerShopBox(shop).getBytes(), packets.getValue().getBytes());
    }

    @Test
    void botBroadcastReadsTheShelfAfterAnInterveningPlayerPurchase() {
        when(character.getPosition()).thenReturn(new Point());
        when(character.getClient()).thenReturn(mock(Client.class));
        when(character.getMap()).thenReturn(mock(MapleMap.class));
        var shop = spy(new HiredMerchant(character, "", 5_030_000));
        shop.setOwnerId(90_000);
        var listing = new PlayerShopItem(item(POTION, 1, 2), (short) 2, 100);
        assertTrue(shop.addItem(listing));
        assertTrue(shop.setOpen(true));
        var buyer = new Character();
        buyer.setClient(client);
        buyer.setName("buyer");
        buyer.setMeso(500);
        buyer.setHiredMerchant(shop);
        when(client.getPlayer()).thenReturn(buyer);
        assertTrue(shop.addVisitor(buyer));
        sent.clear();
        doAnswer(call -> {
            shop.buy(client, 0, (short) 1);
            return call.callRealMethod();
        }).when(shop).broadcastStock(character);
        try (var catalog = mockStatic(ItemInformationProvider.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            shop.botBuy(character, listing, (short) 1);
            byte[] soldOut = PacketCreator.updateHiredMerchant(shop, buyer).getBytes();
            assertArrayEquals(soldOut, sent.get(sent.size() - 2).getBytes());
            assertArrayEquals(soldOut, sent.getLast().getBytes());
        }
        assertEquals(0, listing.getBundles());
        assertEquals(400, buyer.getMeso());
    }

    @Test
    void cappedProceedsCancelTheWholeSale() throws SQLException {
        when(character.getId()).thenReturn(9);
        when(character.getClient()).thenReturn(client);
        when(character.getPosition()).thenReturn(new Point());
        var shop = new HiredMerchant(character, "", 5_030_000);
        var listing = new PlayerShopItem(item(POTION, 1, 2), (short) 2, 100);
        try (var catalog = mockStatic(ItemInformationProvider.class);
             var stores = mockConstruction(MerchantStorage.class, (storage, context) ->
                     when(storage.credit(9, 100)).thenReturn(OptionalInt.empty()))) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertTrue(shop.listItem(character, item(POTION, 1, 4), listing));
            assertTrue(shop.setOpen(true));
            shop.botBuy(new Character(), listing, (short) 1);
            var sale = stores.constructed().getLast();
            verify(sale).credit(9, 100);
            verify(sale, never()).commit();
            verify(sale).close();
        }
        assertEquals(2, listing.getBundles());
        assertTrue(shop.getSold().isEmpty());
    }

    @Test
    void syntheticMerchantNeedsNoDatabaseAndRejectsStaleBotRequests() {
        when(character.getPosition()).thenReturn(new Point());
        when(character.getClient()).thenReturn(client);
        HiredMerchant shop = new HiredMerchant(character, "", 5_030_000);
        shop.setOwnerId(90_000);
        PlayerShopItem listing = new PlayerShopItem(item(POTION, 1, 3), (short) 2, 100);
        try (var stores = mockConstruction(MerchantStorage.class)) {
            assertTrue(shop.addItem(listing));
            assertTrue(shop.setOpen(true));
            shop.botBuy(character, listing, (short) 3);
            shop.botBuy(character, listing, (short) 2);
            shop.botBuy(character, listing, (short) 1);
            assertTrue(stores.constructed().isEmpty());
        }
        assertEquals(1, shop.getSold().size());
        assertEquals(6, shop.getSold().getFirst().getQuantity());
        assertFalse(shop.getItems().getFirst().isExist());
        shop.clearInexistentItems();
        assertTrue(shop.getItems().isEmpty());
    }

    @Test
    void ownerTakeBackRemovesOneSlotAndPreservesDuplicateListings() {
        when(character.getPosition()).thenReturn(new Point());
        when(character.getClient()).thenReturn(client);
        PlayerShop shop = new PlayerShop(character, "", 5_140_000);
        for (int i = 1; i <= 3; i++) shop.addItem(new PlayerShopItem(item(POTION, 1, 2), (short) i, 100));
        try (var catalog = mockStatic(ItemInformationProvider.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            shop.takeItemBack(1, character);
        }
        assertEquals(4, inventory.countById(POTION));
        assertEquals(2, shop.getItems().size());
        assertEquals(3, shop.getItems().get(1).getBundles());
        var reply = ArgumentCaptor.forClass(Packet.class);
        verify(character, times(2)).sendPacket(reply.capture());
        assertArrayEquals(new byte[]{0x3a, 1, 0x1b, 2, 1, 0}, reply.getValue().getBytes());
        assertArrayEquals(new byte[]{0x3a, 1, 0x28, 4, 3, 2, 1},
                PacketCreator.organizeHiredMerchant(0x01020304).getBytes());
    }

    @Test
    void grantFillsExistingStacksAndAddsNewSlotInOnePacket() {
        put(POTION, 1, 6);
        put(POTION, 2, 8);
        try (var catalog = mockStatic(ItemInformationProvider.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertTrue(InventoryManipulator.addById(client, POTION, (short) 13));
        }

        assertEquals(1, sent.size());
        ByteBuffer data = inventoryPacket(0, true, 3);
        assertOperation(data, 1, USE, 1);
        assertEquals(10, data.getShort());
        assertOperation(data, 1, USE, 2);
        assertEquals(10, data.getShort());
        assertAddition(data, USE, 3, POTION, 7, 0);
        assertFalse(data.hasRemaining());
        assertEquals(27, inventory.countById(POTION));
    }

    @Test
    void mergingAGrantWithANewExpirationRefreshesTheOriginalSlot() {
        Item stack = item(POTION, 1, 6);
        long expiration = 1_900_000_000_000L;
        stack.setExpiration(expiration - 60_000);
        inventory.addItemFromDB(stack);
        try (var catalog = mockStatic(ItemInformationProvider.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertTrue(InventoryManipulator.addById(client, POTION, (short) 2, expiration));
        }

        assertSame(stack, inventory.getItem((short) 1));
        assertEquals(expiration, stack.getExpiration());
        assertEquals(8, stack.getQuantity());
        assertEquals(1, sent.size());
        ByteBuffer data = inventoryPacket(0, true, 1);
        assertOperation(data, 0, USE, 1);
        assertEquals(2, data.get());
        assertEquals(POTION, data.getInt());
        assertEquals(0, data.get());
        assertEquals(PacketCreator.getTime(expiration), data.getLong());
        assertEquals(8, data.getShort());
        assertEquals(0, data.getShort()); // owner length
        assertEquals(0, data.getShort()); // flags
        assertFalse(data.hasRemaining());
    }

    @Test
    void refreshingACashStackKeepsItsSerialNumber() {
        int cashItemId = 5_070_000;
        Item stack = item(cashItemId, 1, 2);
        long serialNumber = stack.getCashId();
        Inventory cash = new Inventory(character, InventoryType.CASH, (byte) 2);
        cash.addItemFromDB(stack);
        when(character.getInventory(InventoryType.CASH)).thenReturn(cash);
        when(items.getSlotMax(client, cashItemId)).thenReturn((short) 10);
        when(items.isCash(cashItemId)).thenReturn(true);
        long expiration = 1_900_000_000_000L;
        try (var catalog = mockStatic(ItemInformationProvider.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertTrue(InventoryManipulator.addById(client, cashItemId, (short) 3, expiration));
        }

        assertEquals(1, sent.size());
        ByteBuffer data = inventoryPacket(0, true, 1);
        assertOperation(data, 0, (byte) 5, 1);
        assertEquals(2, data.get());
        assertEquals(cashItemId, data.getInt());
        assertEquals(1, data.get());
        assertEquals(serialNumber, data.getLong());
        assertEquals(PacketCreator.getTime(expiration), data.getLong());
        assertEquals(5, data.getShort());
    }

    @Test
    void pickupWithoutAValidStackLimitDoesNotCreateZeroQuantitySlots() {
        Item drop = item(POTION, 0, 5);
        when(items.getSlotMax(client, POTION)).thenReturn((short) 0);
        try (var catalog = mockStatic(ItemInformationProvider.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertFalse(InventoryManipulator.addFromDrop(client, drop));
        }
        assertEquals(5, drop.getQuantity());
        assertTrue(inventory.list().isEmpty());
        assertEquals(1, sent.size());
        packet(0, 0x1f);
    }

    @Test
    void partialPickupSendsAcceptedQuantityBeforeTheFullResponse() {
        inventory.setSlotLimit(2);
        put(POTION, 1, 7);
        put(OTHER_POTION, 2, 10);
        Item drop = item(POTION, 0, 5);
        try (var catalog = mockStatic(ItemInformationProvider.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            assertFalse(InventoryManipulator.addFromDrop(client, drop));
        }

        assertEquals(2, drop.getQuantity());
        assertEquals(10, inventory.getItem((short) 1).getQuantity());
        assertEquals(3, sent.size());
        ByteBuffer data = inventoryPacket(0, true, 1);
        assertOperation(data, 1, USE, 1);
        assertEquals(10, data.getShort());
        assertFalse(data.hasRemaining());
        assertFalse(inventoryPacket(1, true, 0).hasRemaining());
        ByteBuffer full = packet(2, 0x27);
        assertEquals(0, full.get());
        assertEquals(0xff, Byte.toUnsignedInt(full.get()));
    }

    @Test
    void partialRemovalIsSyncedBeforeInsufficientQuantityIsReported() {
        put(POTION, 1, 4);
        put(POTION, 3, 6);
        assertThrows(RuntimeException.class, () ->
                InventoryManipulator.removeById(client, InventoryType.USE, POTION, 11, false, false));

        assertEquals(0, inventory.countById(POTION));
        assertEquals(1, sent.size());
        ByteBuffer data = inventoryPacket(0, false, 2);
        assertOperation(data, 3, USE, 1);
        assertOperation(data, 3, USE, 3);
        assertFalse(data.hasRemaining());
    }

    @Test
    void consumingRechargeableToZeroKeepsTheSlot() {
        put(THROWING_STAR, 1, 4);
        InventoryManipulator.removeById(client, InventoryType.USE, THROWING_STAR, 4, true, true);

        assertEquals(0, inventory.getItem((short) 1).getQuantity());
        assertEquals(1, sent.size());
        ByteBuffer data = inventoryPacket(0, true, 1);
        assertOperation(data, 1, USE, 1);
        assertEquals(0, data.getShort());
        assertFalse(data.hasRemaining());
    }

    @Test
    void questUsesASingleBatchPerPhaseAndFreesSlotsBeforeGranting() {
        int firstReward = 2_000_002, secondReward = 2_000_003;
        inventory.setSlotLimit(2);
        put(POTION, 1, 1);
        put(OTHER_POTION, 2, 2);
        when(character.getClient()).thenReturn(client);
        doAnswer(invocation -> {
            client.sendPacket(invocation.getArgument(0));
            return null;
        }).when(character).sendPacket(any(Packet.class));
        when(items.getSlotMax(client, firstReward)).thenReturn((short) 10);
        when(items.getSlotMax(client, secondReward)).thenReturn((short) 10);
        Data data = questItems(questItem(0, firstReward, 1), questItem(1, POTION, -1),
                questItem(2, OTHER_POTION, -2), questItem(3, secondReward, 2));
        try (var catalog = mockStatic(ItemInformationProvider.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            new ItemAction(mock(Quest.class), data).run(character, null);
        }

        assertEquals(6, sent.size());
        ByteBuffer debit = inventoryPacket(0, true, 2);
        assertOperation(debit, 3, USE, 1);
        assertOperation(debit, 3, USE, 2);
        assertFalse(debit.hasRemaining());
        assertQuestItemNotice(1, POTION, -1);
        assertQuestItemNotice(2, OTHER_POTION, -2);
        ByteBuffer credit = inventoryPacket(3, true, 2);
        assertAddition(credit, USE, 1, firstReward, 1, 0);
        assertAddition(credit, USE, 2, secondReward, 2, 0);
        assertFalse(credit.hasRemaining());
        assertQuestItemNotice(4, firstReward, 1);
        assertQuestItemNotice(5, secondReward, 2);
        assertEquals(1, inventory.countById(firstReward));
        assertEquals(2, inventory.countById(secondReward));
    }

    @Test
    void questDoesNotAnnounceAnItemThatCouldNotBeGranted() {
        inventory.setSlotLimit(1);
        when(character.getClient()).thenReturn(client);
        doAnswer(invocation -> {
            client.sendPacket(invocation.getArgument(0));
            return null;
        }).when(character).sendPacket(any(Packet.class));
        when(items.getSlotMax(client, OTHER_POTION)).thenReturn((short) 10);
        Data data = questItems(questItem(0, POTION, 1), questItem(1, OTHER_POTION, 1));
        try (var catalog = mockStatic(ItemInformationProvider.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            new ItemAction(mock(Quest.class), data).run(character, null);
        }

        assertEquals(4, sent.size());
        ByteBuffer applied = inventoryPacket(0, true, 1);
        assertAddition(applied, USE, 1, POTION, 1, 0);
        assertFalse(applied.hasRemaining());
        assertFalse(inventoryPacket(1, true, 0).hasRemaining());
        packet(2, 0x27);
        assertQuestItemNotice(3, POTION, 1);
        assertEquals(0, inventory.countById(OTHER_POTION));
    }

    @Test
    void expiredSlotsAreRemovedTogetherEvenWhenSkillsExpireInTheSameTick() throws Exception {
        Character player = spy(new Character());
        player.setClient(client);
        when(client.getPlayer()).thenReturn(player);
        Inventory use = player.getInventory(InventoryType.USE);
        long now = 1_800_000_000_000L;
        Skill expiredSkill = new Skill(1);
        Skill currentSkill = new Skill(2);
        var skills = new LinkedHashMap<Skill, SkillEntry>();
        skills.put(expiredSkill, new SkillEntry((byte) 1, 0, now - 1));
        skills.put(currentSkill, new SkillEntry((byte) 1, 0, -1));
        when(player.getSkills()).thenReturn(Collections.unmodifiableMap(skills));
        doAnswer(invocation -> {
            skills.remove(expiredSkill);
            return null;
        }).when(player).changeSkillLevel(expiredSkill, (byte) -1, 0, -1);
        Item first = item(POTION, 1, 2);
        Item second = item(OTHER_POTION, 2, 3);
        Item current = item(POTION, 3, 4);
        first.setExpiration(now - 1);
        second.setExpiration(now - 2);
        current.setExpiration(now);
        use.addItemFromDB(first);
        use.addItemFromDB(second);
        use.addItemFromDB(current);
        int replacement = 2_000_002;
        when(items.getReplaceOnExpire(POTION)).thenReturn(new Pair<>(replacement, ""));
        when(items.getReplaceOnExpire(OTHER_POTION)).thenReturn(new Pair<>(0, ""));
        when(items.getSlotMax(client, replacement)).thenReturn((short) 10);
        var expire = Character.class.getDeclaredMethod("expireTimedState", long.class);
        expire.setAccessible(true);
        try (var catalog = mockStatic(ItemInformationProvider.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            expire.invoke(player, now);
        }

        assertEquals(List.of(currentSkill), new ArrayList<>(skills.keySet()));
        assertEquals(4, sent.size());
        assertExpirationNotice(0, POTION);
        assertExpirationNotice(1, OTHER_POTION);
        ByteBuffer removal = inventoryPacket(2, false, 2);
        assertOperation(removal, 3, USE, 1);
        assertOperation(removal, 3, USE, 2);
        assertFalse(removal.hasRemaining());
        ByteBuffer add = inventoryPacket(3, true, 1);
        assertAddition(add, USE, 1, replacement, 1, 0);
        assertFalse(add.hasRemaining());
        assertNull(use.getItem((short) 2));
        assertSame(current, use.getItem((short) 3));
    }

    @Test
    void dropDoesNotModifyASlotReplacedBeforeItAcquiresTheLock() {
        put(POTION, 1, 5);
        var map = mock(MapleMap.class);
        var replacement = item(OTHER_POTION, 1, 4);
        when(character.getMap()).thenAnswer(invocation -> {
            inventory.removeSlot((short) 1);
            inventory.addItemFromDB(replacement);
            return map;
        });
        when(character.getPosition()).thenReturn(new Point(0, 0));
        InventoryManipulator.drop(client, InventoryType.USE, (short) 1, (short) 2);

        assertSame(replacement, inventory.getItem((short) 1));
        assertEquals(4, replacement.getQuantity());
        assertEquals(1, sent.size());
        packet(0, 0x1f);
        verifyNoInteractions(map);
    }

    @Test
    void movingToTheSameSlotDoesNotModifyTheInventory() {
        put(POTION, 1, 5);
        InventoryManipulator.move(client, InventoryType.USE, (short) 1, (short) 1);

        assertEquals(5, inventory.getItem((short) 1).getQuantity());
        assertEquals(1, sent.size());
        packet(0, 0x1f);
    }

    @Test
    void mergeAndCompactAppliesOrderedChangesBeforeTheCompletionPackets() {
        put(POTION, 2, 4);
        put(POTION, 4, 3);
        put(OTHER_POTION, 6, 5);
        gather();

        assertEquals(7, inventory.getItem((short) 1).getQuantity());
        assertEquals(OTHER_POTION, inventory.getItem((short) 2).getItemId());
        assertNull(inventory.getItem((short) 4));
        assertNull(inventory.getItem((short) 6));
        assertEquals(3, sent.size());
        ByteBuffer data = inventoryPacket(0, true, 4);
        assertOperation(data, 3, USE, 4);
        assertOperation(data, 1, USE, 2);
        assertEquals(7, data.getShort());
        assertOperation(data, 2, USE, 2);
        assertEquals(1, data.getShort());
        assertOperation(data, 2, USE, 6);
        assertEquals(2, data.getShort());
        assertFalse(data.hasRemaining());
        ByteBuffer finished = packet(1, 0x34);
        assertEquals(0, finished.get());
        assertEquals(USE, finished.get());
        assertFalse(finished.hasRemaining());
        packet(2, 0x1f);
    }

    @Test
    void gatherSendsAnOccupiedSlotSwapBeforeCompactingThoseSlots() {
        Item first = item(THROWING_STAR, 2, 4);
        Item latest = item(THROWING_STAR, 4, 3);
        inventory.addItemFromDB(first);
        inventory.addItemFromDB(latest);
        when(items.getSlotMax(client, THROWING_STAR)).thenReturn((short) 10);
        gather();

        assertSame(latest, inventory.getItem((short) 1));
        assertSame(first, inventory.getItem((short) 2));
        assertEquals(4, sent.size());
        ByteBuffer swap = inventoryPacket(0, true, 1);
        assertOperation(swap, 2, USE, 4);
        assertEquals(2, swap.getShort());
        assertFalse(swap.hasRemaining());
        ByteBuffer compact = inventoryPacket(1, true, 2);
        assertOperation(compact, 2, USE, 2);
        assertEquals(1, compact.getShort());
        assertOperation(compact, 2, USE, 4);
        assertEquals(2, compact.getShort());
        assertFalse(compact.hasRemaining());
        packet(2, 0x34);
        packet(3, 0x1f);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlineAdminWriteKeepsTheInventoryLockedThroughPacketEnqueue(boolean delete) {
        int characterId = 42;
        short slot = 1;
        short quantity = 7;
        Item stack = spy(item(POTION, slot, 6));
        Inventory tracked = spy(inventory);
        tracked.addItemFromDB(stack);
        when(character.getInventory(InventoryType.USE)).thenReturn(tracked);

        Server server = mock(Server.class);
        World world = mock(World.class);
        PlayerStorage players = mock(PlayerStorage.class);
        when(server.getWorlds()).thenReturn(List.of(world));
        when(world.getPlayerStorage()).thenReturn(players);
        when(players.getCharacterById(characterId)).thenReturn(character);
        InventorySearchRtnDTO edit = InventorySearchRtnDTO.builder().characterId(characterId)
                .itemId(POTION).position(slot).inventoryType(USE).online(true).quantity(quantity).build();
        InventoryService service = new InventoryService(null, null, null, null, null);
        try (var servers = mockStatic(Server.class);
             var catalog = mockStatic(ItemInformationProvider.class)) {
            servers.when(Server::getInstance).thenReturn(server);
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            if (delete) {
                service.deleteInventory(edit);
            } else {
                service.updateInventory(edit);
            }
        }

        var order = inOrder(tracked, stack, character);
        order.verify(tracked).lockInventory();
        order.verify(tracked).getItem(slot);
        if (delete) {
            order.verify(tracked).removeSlot(slot);
        } else {
            order.verify(stack).setQuantity(quantity);
        }
        var packet = ArgumentCaptor.forClass(Packet.class);
        order.verify(character).sendPacket(packet.capture());
        order.verify(tracked).unlockInventory();
        sent.add(packet.getValue());
        inventoryPacket(0, false, delete ? 1 : 2);
    }

    @Test
    void gameplayWritesDoNotOvertakeAnAlreadyEnqueuedAdminWrite() throws Exception {
        Client connection = Client.createMock();
        Packet admin = PacketCreator.modifyInventory(false, List.of(new ModifyInventory(1, item(POTION, 1, 7))));
        Packet gameplay = PacketCreator.modifyInventory(true, List.of(new ModifyInventory(1, item(POTION, 1, 10))));
        Packet finished = PacketCreator.finishedSort(USE);
        List<Packet> written = new ArrayList<>();
        var channel = new LocalChannel();
        var eventLoop = new DefaultEventLoop();
        try {
            channel.pipeline().addLast(new ChannelOutboundHandlerAdapter() {
                @Override
                public void write(ChannelHandlerContext ctx, Object message, ChannelPromise promise) {
                    written.add((Packet) message);
                    promise.setSuccess();
                }
            });
            eventLoop.register(channel).sync();
            var ioChannel = Client.class.getDeclaredField("ioChannel");
            ioChannel.setAccessible(true);
            ioChannel.set(connection, channel);

            var gameplayRunning = new CountDownLatch(1);
            var adminEnqueued = new CountDownLatch(1);
            var gameplayTask = eventLoop.submit(() -> {
                gameplayRunning.countDown();
                adminEnqueued.await();
                connection.sendPacket(gameplay);
                connection.sendPacket(finished);
                assertEquals(List.of(admin, gameplay, finished), written);
                return null;
            });
            try {
                gameplayRunning.await();
                connection.sendPacket(admin);
            } finally {
                adminEnqueued.countDown();
            }
            gameplayTask.sync();
            Packet later = PacketCreator.finishedSort2(USE);
            connection.sendPacket(later);
            eventLoop.submit(() -> {}).sync();
            assertEquals(List.of(admin, gameplay, finished, later), written);
        } finally {
            channel.close().syncUninterruptibly();
            eventLoop.shutdownGracefully(0, 0, TimeUnit.NANOSECONDS).syncUninterruptibly();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {254, 255})
    void countLimitDoesNotSeparateAnOperationPair(int firstCount) {
        Item source = item(POTION, 1, 0);
        Item target = item(POTION, 2, 10);
        try (var changes = new InventoryOperationBatch(client, true)) {
            for (int i = 0; i < firstCount; i++) {
                changes.add(1, target);
            }
            changes.addPair(3, source, 1, target);
        }
        assertEquals(2, sent.size());
        ByteBuffer data = inventoryPacket(0, false, firstCount);
        for (int i = 0; i < firstCount; i++) {
            assertOperation(data, 1, USE, 2);
            assertEquals(10, data.getShort());
        }
        assertFalse(data.hasRemaining());
        ByteBuffer pair = inventoryPacket(1, true, 2);
        assertOperation(pair, 3, USE, 1);
        assertOperation(pair, 1, USE, 2);
        assertEquals(10, pair.getShort());
        assertFalse(pair.hasRemaining());
    }

    @Test
    void byteLimitAlsoKeepsReplacementTogether() {
        String owner = "a".repeat(255);
        try (var catalog = mockStatic(ItemInformationProvider.class);
             var changes = new InventoryOperationBatch(client, true)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            for (int pos = 1; pos <= 117; pos++) {
                Item use = item(POTION, pos, 1);
                Item etc = item(ETC_ITEM, pos, 1);
                use.setOwner(owner);
                etc.setOwner(owner);
                changes.add(0, use);
                changes.add(0, etc);
            }
            Item replacement = item(POTION, 1, 2);
            replacement.setOwner(owner);
            changes.addPair(3, replacement, 0, replacement);
        }

        assertEquals(2, sent.size());
        assertTrue(sent.getFirst().getBytes().length + Integer.BYTES <= 0xffff);
        ByteBuffer data = inventoryPacket(0, false, 234);
        for (int pos = 1; pos <= 117; pos++) {
            assertAddition(data, USE, pos, POTION, 1, 255);
            assertAddition(data, (byte) 4, pos, ETC_ITEM, 1, 255);
        }
        assertFalse(data.hasRemaining());
        ByteBuffer replacement = inventoryPacket(1, true, 2);
        assertOperation(replacement, 3, USE, 1);
        assertAddition(replacement, USE, 1, POTION, 2, 255);
        assertFalse(replacement.hasRemaining());
    }

    @Test
    void singlePacketEncoderRejectsOverflowAndKeepsTheEquipmentTrailer() {
        ModifyInventory move = new ModifyInventory(2, item(1_000_000, -5, 1), (short) 1);
        assertThrows(IllegalArgumentException.class,
                () -> PacketCreator.modifyInventory(true, Collections.nCopies(256, move)));
        sent.add(PacketCreator.modifyInventory(true, List.of(move)));
        ByteBuffer data = inventoryPacket(0, true, 1);
        assertOperation(data, 2, (byte) 1, 1);
        assertEquals(-5, data.getShort());
        assertEquals(2, data.get());
        assertFalse(data.hasRemaining());
    }

    private static Data questItems(Data... items) {
        Data data = mock(Data.class);
        when(data.getChildren()).thenReturn(List.of(items));
        return data;
    }

    private static Data questItem(int index, int itemId, int count) {
        Data item = mock(Data.class);
        Data id = mock(Data.class);
        Data quantity = mock(Data.class);
        when(item.getName()).thenReturn(Integer.toString(index));
        when(item.getChildByPath("id")).thenReturn(id);
        when(item.getChildByPath("count")).thenReturn(quantity);
        when(id.getData()).thenReturn(itemId);
        when(quantity.getData()).thenReturn(count);
        return item;
    }

    private void assertQuestItemNotice(int index, int itemId, int quantity) {
        ByteBuffer data = packet(index, SendOpcode.SHOW_ITEM_GAIN_INCHAT.getValue());
        assertEquals(3, data.get());
        assertEquals(1, data.get());
        assertEquals(itemId, data.getInt());
        assertEquals(quantity, data.getInt());
        assertFalse(data.hasRemaining());
    }

    private void assertExpirationNotice(int index, int itemId) {
        ByteBuffer data = packet(index, 0x27);
        assertEquals(2, data.get());
        assertEquals(itemId, data.getInt());
        assertFalse(data.hasRemaining());
    }

    private void gather() {
        InPacket request = mock(InPacket.class);
        when(request.readByte()).thenReturn(USE);
        when(character.getAutoBanManager()).thenReturn(mock(AutobanManager.class));
        Server server = mock(Server.class);
        try (var catalog = mockStatic(ItemInformationProvider.class);
             var gameConfig = mockStatic(GameConfig.class);
             var servers = mockStatic(Server.class)) {
            catalog.when(ItemInformationProvider::getInstance).thenReturn(items);
            gameConfig.when(() -> GameConfig.getServerBoolean("use_item_sort")).thenReturn(true);
            servers.when(Server::getInstance).thenReturn(server);
            new InventoryMergeHandler().handlePacket(request, client);
        }
    }

    private void put(int itemId, int slot, int quantity) {
        inventory.addItemFromDB(item(itemId, slot, quantity));
    }

    private static Item item(int itemId, int slot, int quantity) {
        return new Item(itemId, (short) slot, (short) quantity);
    }

    private ByteBuffer packet(int index, int opcode) {
        ByteBuffer data = ByteBuffer.wrap(sent.get(index).getBytes()).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(opcode, Short.toUnsignedInt(data.getShort()));
        return data;
    }

    private ByteBuffer inventoryPacket(int index, boolean releaseRequest, int count) {
        ByteBuffer data = packet(index, 0x1d);
        assertEquals(releaseRequest ? 1 : 0, data.get());
        assertEquals(count, Byte.toUnsignedInt(data.get()));
        return data;
    }

    private static void assertOperation(ByteBuffer data, int mode, byte type, int position) {
        assertEquals(mode, data.get());
        assertEquals(type, data.get());
        assertEquals(position, data.getShort());
    }

    private static void assertAddition(ByteBuffer data, byte type, int position, int itemId, int quantity, int ownerLength) {
        assertOperation(data, 0, type, position);
        assertEquals(2, data.get());
        assertEquals(itemId, data.getInt());
        assertEquals(0, data.get());
        data.getLong(); // expiration
        assertEquals(quantity, data.getShort());
        assertEquals(ownerLength, Short.toUnsignedInt(data.getShort()));
        data.position(data.position() + ownerLength);
        assertEquals(0, data.getShort());
    }
}
