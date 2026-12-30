package org.gms.server.maps;

import io.netty.channel.ChannelHandlerContext;
import org.gms.client.BotClient;
import org.gms.client.Character;
import org.gms.client.Client;
import org.gms.client.inventory.Pet;
import org.gms.config.GameConfig;
import org.gms.constants.id.MapId;
import org.gms.constants.id.MobId;
import org.gms.constants.skills.Bishop;
import org.gms.constants.skills.Corsair;
import org.gms.constants.skills.Outlaw;
import org.gms.constants.skills.Ranger;
import org.gms.constants.skills.Sniper;
import org.gms.constants.skills.WindArcher;
import org.gms.manager.ServerManager;
import org.gms.net.opcodes.SendOpcode;
import org.gms.net.packet.Packet;
import org.gms.net.server.Server;
import org.gms.net.server.channel.handlers.PlayerMapTransitionHandler;
import org.gms.net.server.services.task.channel.OverallService;
import org.gms.net.server.services.type.ChannelServices;
import org.gms.net.server.world.Party;
import org.gms.net.server.world.PartyCharacter;
import org.gms.net.server.world.World;
import org.gms.property.ServiceProperty;
import org.gms.server.ThreadManager;
import org.gms.server.TimerManager;
import org.gms.server.life.LifeFactory;
import org.gms.server.life.Monster;
import org.gms.server.life.MonsterInformationProvider;
import org.gms.server.life.MonsterStats;
import org.gms.server.partyquest.Pyramid;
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

import java.awt.Point;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.RETURNS_MOCKS;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyLong;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MapleMapNetworkPlayersTest {
    @BeforeAll
    static void stubHost() {
        ApplicationContext context = mock(ApplicationContext.class, RETURNS_DEEP_STUBS);
        ConfigService configs = mock(ConfigService.class);
        when(configs.loadGameConfigs()).thenReturn(List.of());
        when(context.getBean(ConfigService.class)).thenReturn(configs);
        ServiceProperty properties = mock(ServiceProperty.class);
        when(properties.getLanguage()).thenReturn("zh-CN");
        when(context.getBean(ServiceProperty.class)).thenReturn(properties);
        MessageSource messages = mock(MessageSource.class);
        when(messages.getMessage(anyString(), any(Object[].class), any(Locale.class))).thenAnswer(i -> i.getArgument(0));
        when(context.getBean(anyString(), eq(MessageSource.class))).thenReturn(messages);
        new ServerManager().setApplicationContext(context);
    }

    private static Client connectedClient(Server server, ChannelHandlerContext context, List<Packet> written) {
        when(server.isOnline()).thenReturn(true);
        when(context.channel().remoteAddress()).thenReturn(new InetSocketAddress(0));
        when(context.channel().writeAndFlush(any(Packet.class))).thenAnswer(i -> {
            written.add(i.getArgument(0));
            return null;
        });
        Client client = Client.createChannelClient(1, "127.0.0.1", null, 0, 1);
        client.channelActive(context);
        return client;
    }

    @Test
    void fieldPacketsFollowTheVisitAcrossQueuedAndInlineWrites() {
        Server server = mock(Server.class);
        ChannelHandlerContext context = mock(ChannelHandlerContext.class, RETURNS_DEEP_STUBS);
        var written = new ArrayList<Packet>();
        try (var servers = mockStatic(Server.class)) {
            servers.when(Server::getInstance).thenReturn(server);
            Client client = connectedClient(server, context, written);
            Character player = character(1, client);
            client.setPlayer(player);
            MapleMap map = new MapleMap(105100300, 0, 1, 105100100, 1);
            MapleMap otherInstance = new MapleMap(105100300, 0, 1, 105100100, 1);
            when(player.getMap()).thenReturn(map);
            var first = new Client.FieldRecipient(player, map);
            Packet stale = mock(Packet.class);
            Packet inventory = mock(Packet.class);
            Packet spawn = mock(Packet.class);
            Packet control = mock(Packet.class);
            first.sendPacket(stale);
            client.sendPacket(inventory);

            // The protocol byte repeats after 256 warps. Keep the full visit number server-side.
            for (int i = 0; i < 255; i++) {
                client.finishFieldMovementTransition(client.beginFieldMovementTransition());
            }
            int next = client.beginFieldMovementTransition();
            assertEquals(Client.INITIAL_FIELD_KEY, next & 0xff);
            var current = new Client.FieldRecipient(player, map);
            current.sendPacket(spawn);
            when(context.channel().eventLoop().inEventLoop()).thenReturn(true);
            first.sendPacket(stale);
            new Client.FieldRecipient(player, otherInstance).sendPacket(stale);
            current.sendPacket(control);
            client.finishFieldMovementTransition(next);
            assertEquals(List.of(inventory, spawn, control), written);

            // An inline write drains earlier packets first. Their callbacks can start a warp.
            when(context.channel().eventLoop().inEventLoop()).thenReturn(false);
            client.sendPacket(inventory);
            var channel = context.channel();
            doAnswer(i -> {
                written.add(inventory);
                client.beginFieldMovementTransition();
                return null;
            }).when(channel).writeAndFlush(inventory);
            when(context.channel().eventLoop().inEventLoop()).thenReturn(true);
            current.sendPacket(stale);
            assertEquals(List.of(inventory, spawn, control, inventory), written);
        }
    }

    private static Character enterPlayer(Client client, MapleMap map, int id) {
        Character player = Character.getDefault(client);
        player.setId(id);
        player.setName("Player" + id);
        player.setLoggedIn(true);
        player.markPresentInWorld();
        player.setMap(map);
        client.setPlayer(player);
        when(client.getChannelServer().getPlayerStorage().getCharacterById(id)).thenReturn(player);
        map.addPlayer(player);
        return player;
    }

    @Test
    void rangedSpawnsAndDoorUpdatesUseTheVisitCapturedOnEntry() {
        MapleMap map = new MapleMap(105100300, 0, 1, 105100100, 1);
        map.setOnFirstUserEnter("");
        map.setOnUserEnter("");
        Server server = mock(Server.class, RETURNS_DEEP_STUBS);
        var context = mock(ChannelHandlerContext.class, RETURNS_DEEP_STUBS);
        when(context.channel().eventLoop().inEventLoop()).thenReturn(true);
        var written = new ArrayList<Packet>();
        try (var servers = mockStatic(Server.class);
             var timers = mockStatic(TimerManager.class);
             var configs = mockStatic(GameConfig.class)) {
            servers.when(Server::getInstance).thenReturn(server);
            timers.when(TimerManager::getInstance).thenReturn(mock(TimerManager.class));
            Client client = connectedClient(server, context, written);
            Character player = enterPlayer(client, map, 42);
            DoorObject door = new DoorObject(player.getId(), new MapleMap(105100100, 0, 1, 105100100, 1),
                    map, -1, new Point(), new Point());
            written.clear();
            door.sendSpawnData(client);
            assertEquals(1, written.size());
            door.sendDestroyData(client, true);
            assertEquals(3, written.size());
            written.clear();

            // Warp starts after recipient selection, before the spawn packet is ready.
            Reactor reactor = mock(Reactor.class);
            when(reactor.getPosition()).thenReturn(new Point());
            when(reactor.makeSpawnData()).thenAnswer(i -> {
                client.beginFieldMovementTransition();
                return mock(Packet.class);
            });
            map.spawnReactor(reactor);
            verify(reactor).makeSpawnData();
            assertTrue(written.isEmpty());
            // The old map is still attached. A party update must not borrow the new generation.
            door.sendSpawnData(client);
            door.sendDestroyData(client, true);
            assertTrue(written.isEmpty());
        }
    }

    private static Summon summon(int skill, Point position, SummonMovementType movement) {
        Character owner = mock(Character.class);
        when(owner.getSkillLevel(any())).thenReturn((byte) 1);
        return new Summon(owner, skill, position, movement);
    }

    @ParameterizedTest
    @CsvSource({Outlaw.OCTOPUS + ", 59", Corsair.WRATH_OF_THE_OCTOPI + ", 60",
            Ranger.PUPPET + ", 59", Sniper.PUPPET + ", 59", WindArcher.PUPPET + ", 59"})
    void stationarySummonUsesItsOwnPlatformOnSpawnAndLateEntry(int skill, int y) {
        MapleMap map = new MapleMap(100000000, 0, 1, 100000000, 1);
        map.setOnFirstUserEnter("");
        map.setOnUserEnter("");
        FootholdTree ground = new FootholdTree(new Point(), new Point(200, 200));
        ground.insert(new Foothold(new Point(0, 150), new Point(200, 150), 7));
        ground.insert(new Foothold(new Point(100, 0), new Point(100, 100), 8));
        Foothold slope = new Foothold(new Point(0, 100), new Point(200, 20), 0x123);
        ground.insert(slope);
        map.setFootholds(ground);
        assertEquals(60, slope.calculateFooting(100));
        Summon placed = summon(skill, new Point(100, y), SummonMovementType.STATIONARY);
        placed.setStance(1);
        when(placed.getOwner().getPosition()).thenReturn(new Point(100, 150));

        Server server = mock(Server.class, RETURNS_DEEP_STUBS);
        var context = mock(ChannelHandlerContext.class, RETURNS_DEEP_STUBS);
        when(context.channel().eventLoop().inEventLoop()).thenReturn(true);
        var written = new ArrayList<Packet>();
        try (var servers = mockStatic(Server.class);
             var timers = mockStatic(TimerManager.class);
             var configs = mockStatic(GameConfig.class)) {
            servers.when(Server::getInstance).thenReturn(server);
            timers.when(TimerManager::getInstance).thenReturn(mock(TimerManager.class));
            Client client = connectedClient(server, context, written);
            enterPlayer(client, map, 42);
            written.clear();
            map.spawnSummon(placed);
            placed.sendSpawnData(client);
            assertEquals(2, written.size());
            for (int i = 0; i < written.size(); i++) {
                ByteBuffer p = ByteBuffer.wrap(written.get(i).getBytes()).order(ByteOrder.LITTLE_ENDIAN);
                assertEquals(SendOpcode.SPAWN_SPECIAL_MAPOBJECT.getValue(), p.getShort());
                assertEquals(skill, p.getInt(10));
                assertEquals(y, p.getShort(18));
                assertEquals(1, p.get(20)); // stance
                assertEquals(0x123, p.getShort(21));
                assertEquals(0, p.get(23)); // stationary
                assertEquals(placed.isPuppet() ? 0 : 1, p.get(24));
                assertEquals(i, p.get(25)); // only the first spawn plays the animation
            }
        }
    }

    @Test
    void flyingAndUnsupportedSummonsNeverBindToAFoothold() {
        MapleMap map = new MapleMap(100000000, 0, 1, 100000000, 1);
        FootholdTree ground = new FootholdTree(new Point(), new Point(200, 200));
        ground.insert(new Foothold(new Point(0, 100), new Point(200, 100), 17));
        map.setFootholds(ground);
        Point at = new Point(100, 100);
        for (Summon other : List.of(summon(Outlaw.GAVIOTA, at, SummonMovementType.CIRCLE_FOLLOW),
                summon(Bishop.BAHAMUT, at, SummonMovementType.FOLLOW))) {
            map.spawnSummon(other);
            assertEquals(0, spawnFoothold(other));
        }

        Summon turret = summon(Outlaw.OCTOPUS, at, SummonMovementType.STATIONARY);
        map.spawnSummon(turret);
        assertEquals(17, spawnFoothold(turret));
        map.removeMapObject(turret);
        turret.setPosition(new Point(100, 40));
        map.spawnSummon(turret);
        assertEquals(0, spawnFoothold(turret));
    }

    private static int spawnFoothold(Summon summon) {
        return ByteBuffer.wrap(PacketCreator.spawnSummon(summon, false).getBytes())
                .order(ByteOrder.LITTLE_ENDIAN).getShort(21);
    }

    @ParameterizedTest
    @CsvSource({"105100300, 8830000, false", "105100400, 8830007, false", "105100300, 8830000, true"})
    void respawnLeavesBalrogAndItsControllersInTheTomb(int field, int body, boolean withTeammate) {
        MapleMap tomb = new MapleMap(field, 0, 1, 105100100, 1);
        MapleMap town = new MapleMap(105100100, 0, 1, 105040300, 1);
        for (MapleMap m : List.of(tomb, town)) {
            m.setOnFirstUserEnter("");
            m.setOnUserEnter("");
        }
        Portal portal = mock(Portal.class);
        when(portal.getTargetMapId()).thenReturn(MapId.NONE);
        when(portal.getPosition()).thenReturn(new Point(0, 0));
        town.addPortal(portal);
        Server server = mock(Server.class, RETURNS_DEEP_STUBS);
        when(server.getWorld(0).getChannel(1).getServiceAccess(ChannelServices.OVERALL))
                .thenReturn(mock(OverallService.class));
        TimerManager timer = mock(TimerManager.class);
        ThreadManager threadManager = mock(ThreadManager.class);
        ArrayDeque<Runnable> updates = new ArrayDeque<>();
        doAnswer(i -> {
            i.getArgument(0, Runnable.class).run();
            return null;
        }).when(threadManager).newTask(any(Runnable.class));
        when(timer.schedule(any(Runnable.class), eq(200L))).thenAnswer(i -> {
            updates.add(i.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        try (var servers = mockStatic(Server.class);
             var threads = mockStatic(ThreadManager.class);
             var timers = mockStatic(TimerManager.class);
             var configs = mockStatic(GameConfig.class)) {
            servers.when(Server::getInstance).thenReturn(server);
            threads.when(ThreadManager::getInstance).thenReturn(threadManager);
            timers.when(TimerManager::getInstance).thenReturn(timer);
            configs.when(() -> GameConfig.getServerInt("map_visited_size")).thenReturn(10);
            ChannelHandlerContext context = mock(ChannelHandlerContext.class, RETURNS_DEEP_STUBS);
            var written = new ArrayList<Packet>();
            Client client = connectedClient(server, context, written);
            when(context.channel().eventLoop().inEventLoop()).thenReturn(true);
            when(client.getChannelServer().getMapFactory().getMap(town.getId())).thenReturn(town);
            Character player = enterPlayer(client, tomb, 42);
            Character teammate;
            ChannelHandlerContext other = mock(ChannelHandlerContext.class, RETURNS_DEEP_STUBS);
            if (withTeammate) {
                when(other.channel().eventLoop().inEventLoop()).thenReturn(true);
                // Player appearance loads equipment data from the database. Only stub the join.
                try (var appearance = mockStatic(PacketCreator.class, RETURNS_MOCKS)) {
                    teammate = enterPlayer(connectedClient(server, other, new ArrayList<>()), tomb, 43);
                }
            } else {
                teammate = null;
            }

            // BalrogBattle starts with a fake body and two active parts.
            MonsterStats stats = new MonsterStats();
            stats.setHp(10000);
            stats.setBoss(true);
            for (int id : new int[]{body, body + 2, body + 6}) {
                Monster part = new Monster(id, stats);
                part.setPosition(new Point(412, 258));
                if (id == body) {
                    tomb.spawnFakeMonster(part);
                } else {
                    tomb.spawnMonster(part);
                }
            }
            new PlayerMapTransitionHandler().handlePacket(null, client);
            player.updateHp(0);
            updates.remove().run();
            assertFalse(player.isAlive());
            assertEquals(3, player.getNumControlledMonsters());
            written.clear();
            Monster last = new ArrayList<>(player.getControlledMonsters()).getLast();
            if (withTeammate) {
                // While the first part is being handed over, another hit already took the last one.
                var channel = other.channel();
                doAnswer(i -> {
                    if (last.getController() == player) {
                        last.aggroSwitchController(teammate, true);
                    }
                    return null;
                }).when(channel).writeAndFlush(any(Packet.class));
            }

            player.respawn(tomb.getReturnMapId());

            assertEquals(town, player.getMap());
            assertTrue(town.getAllMonsters().isEmpty());
            assertEquals(3, tomb.getAllMonsters().size());
            assertEquals(0, player.getNumControlledMonsters());
            for (Monster monster : tomb.getAllMonsters()) {
                assertSame(teammate, monster.getController());
                monster.aggroSwitchController(player, true); // A late attempt from a pre-warp candidate list.
                assertSame(teammate, monster.getController());
            }
            if (withTeammate) {
                assertEquals(3, teammate.getNumControlledMonsters());
                assertTrue(last.isControllerHasAggro(), "The old controller's snapshot must not reset fresh aggro");
                // A stop notification can re-enter control assignment before removal finishes.
                var channel = other.channel();
                doAnswer(i -> {
                    if (last.getController() == null) {
                        last.aggroSwitchController(teammate, true);
                    }
                    return null;
                }).when(channel).writeAndFlush(any(Packet.class));
                last.aggroRemoveController();
                assertSame(teammate, last.getController());
                assertEquals(3, teammate.getNumControlledMonsters());
            }
            boolean warped = false;
            for (Packet packet : written) {
                ByteBuffer p = ByteBuffer.wrap(packet.getBytes()).order(ByteOrder.LITTLE_ENDIAN);
                int opcode = p.getShort() & 0xffff;
                if (opcode == SendOpcode.SET_FIELD.getValue()) {
                    warped = true;
                } else if (opcode == SendOpcode.SPAWN_MONSTER_CONTROL.getValue()) {
                    assertFalse(warped, "Old controller packets must precede SET_FIELD");
                    assertEquals(0, p.get(), "A departing player must not regain control");
                } else if (warped) {
                    assertFalse(opcode == SendOpcode.SPAWN_MONSTER.getValue());
                }
            }
            assertTrue(warped);
        }
    }

    @Test
    void spawnPacketsAndLivePresenceFollowNetworkPlayersOnThisMap() {
        MapleMap map = new MapleMap(100000000, 0, 1, 100000000, 1, List.of(mock(MapTrap.class)));
        MapleMap otherInstance = new MapleMap(100000000, 0, 1, 100000000, 1);
        map.setOnFirstUserEnter("");
        map.setOnUserEnter("");
        Client headless = mock(BotClient.class);
        Character bot = character(20_001, headless);
        Character secondBot = character(20_002, headless);
        when(secondBot.isGM()).thenReturn(true);
        Character player = character(1, mock(Client.class));
        Character gm = character(2, mock(Client.class));
        when(gm.isGM()).thenReturn(true);

        World world = mock(World.class);
        Server server = mock(Server.class);
        TimerManager timer = mock(TimerManager.class);
        when(server.getWorld(0)).thenReturn(world);
        try (var servers = mockStatic(Server.class);
             var timers = mockStatic(TimerManager.class);
             var configs = mockStatic(GameConfig.class);
             var packets = mockStatic(PacketCreator.class)) {
            servers.when(Server::getInstance).thenReturn(server);
            timers.when(TimerManager::getInstance).thenReturn(timer);

            map.addPlayer(bot);
            map.addPlayer(secondBot);
            assertFalse(map.hasRealPlayers());
            assertTrue(map.getRealPlayers().isEmpty());
            packets.verify(() -> PacketCreator.spawnPlayerMapObject(headless, secondBot, true), never());
            packets.clearInvocations();

            map.broadcastSpawnPlayerMapObjectMessage(bot, bot, false);
            map.broadcastGMSpawnPlayerMapObjectMessage(bot, bot, false);
            map.broadcastUpdateCharLookMessage(bot, bot);
            packets.verifyNoInteractions();

            when(player.isChangingMaps()).thenReturn(true);
            when(gm.isChangingMaps()).thenReturn(true);
            map.addPlayer(player);
            map.addPlayer(gm);
            map.startTrapsFor(bot);
            assertEquals(0, map.getTrapStartTime());
            Client playerClient = player.getClient();
            when(playerClient.getPlayer()).thenReturn(player);
            when(player.getMap()).thenReturn(map);
            when(player.isChangingMaps()).thenReturn(false);
            new PlayerMapTransitionHandler().handlePacket(null, playerClient);
            long startedAt = map.getTrapStartTime();
            assertTrue(startedAt > 0);
            when(gm.isChangingMaps()).thenReturn(false);
            map.startTrapsFor(gm);
            assertEquals(startedAt, map.getTrapStartTime());
            assertTrue(map.hasRealPlayers());
            assertEquals(List.of(player, gm), map.getRealPlayers());
            assertFalse(otherInstance.hasRealPlayers());
            packets.clearInvocations();

            Client gmClient = gm.getClient();
            Packet playerSpawn = mock(Packet.class);
            Packet gmSpawn = mock(Packet.class);
            packets.when(() -> PacketCreator.spawnPlayerMapObject(playerClient, bot, false)).thenReturn(playerSpawn);
            packets.when(() -> PacketCreator.spawnPlayerMapObject(gmClient, bot, false)).thenReturn(gmSpawn);
            map.broadcastSpawnPlayerMapObjectMessage(bot, bot, false);
            map.broadcastSpawnPlayerMapObjectMessage(player, player, true);
            map.broadcastGMSpawnPlayerMapObjectMessage(bot, bot, true);
            packets.verify(() -> PacketCreator.spawnPlayerMapObject(playerClient, bot, false));
            packets.verify(() -> PacketCreator.spawnPlayerMapObject(gmClient, bot, false));
            packets.verify(() -> PacketCreator.spawnPlayerMapObject(gmClient, player, true));
            packets.verify(() -> PacketCreator.spawnPlayerMapObject(gmClient, bot, true));
            packets.verifyNoMoreInteractions();
            verify(playerClient).sendPacket(playerSpawn);
            verify(gmClient).sendPacket(gmSpawn);

            map.removePlayer(player);
            assertEquals(startedAt, map.getTrapStartTime());
            assertEquals(List.of(gm), map.getRealPlayers());
            when(gm.getClient()).thenReturn(null);
            Packet message = mock(Packet.class);
            map.broadcastMessage(message);
            map.broadcastMessage(message); // consumes the deferred disconnect from the first broadcast
            assertFalse(map.hasRealPlayers());
            assertTrue(map.getRealPlayers().isEmpty());
            assertEquals(List.of(bot, secondBot), map.getAllPlayers());
            map.startTrapsFor(player);
            assertEquals(0, map.getTrapStartTime());

            when(secondBot.getClient()).thenReturn(playerClient);
            map.addPlayer(secondBot);
            assertTrue(map.getTrapStartTime() > 0);
            assertEquals(List.of(secondBot), map.getRealPlayers());
            when(secondBot.getClient()).thenReturn(headless);
            map.addPlayer(secondBot);
            assertEquals(0, map.getTrapStartTime());
            assertFalse(map.hasRealPlayers());
            assertEquals(List.of(bot, secondBot), map.getAllPlayers());
        }
    }

    @ParameterizedTest
    @CsvSource({
            "926020100, 9700004, 2, 40, 500",
            "926020100, 9700004, 6, 50, 500",
            "926021201, 9700010, 6, 50, 1000",
            "926022304, 9700016, 6, 50, 1500",
            "926023504, 9700028, 6, 50, 2000"
    })
    void pyramidRespawnCountsBotsAndRefillsTheFullWave(int mapId, int monsterId, int partySize, int target, int hp) {
        MapleMap room = new MapleMap(mapId, 0, 1, MapId.NETTS_PYRAMID, 1);
        room.setOnFirstUserEnter("");
        room.setOnUserEnter("");
        room.setMobCapacity(70);
        room.setPyramidGaugeRules(new Pyramid.GaugeRules(200, 3, 1, 5, 10));
        FootholdTree footholds = new FootholdTree(new Point(-100, -100), new Point(100, 100));
        footholds.insert(new Foothold(new Point(-100, 0), new Point(100, 0), 1));
        room.setFootholds(footholds);

        AtomicLong time = new AtomicLong(10_000);
        Server server = mock(Server.class);
        World world = mock(World.class);
        TimerManager timer = mock(TimerManager.class);
        when(server.getWorld(0)).thenReturn(world);
        when(server.getCurrentTime()).thenAnswer(inv -> time.get());

        MonsterStats stats = new MonsterStats();
        stats.setHp(1);
        Monster template = new Monster(monsterId, stats);
        template.setPosition(new Point(0, -10));
        Pyramid pyramid = mock(Pyramid.class);
        try (var servers = mockStatic(Server.class);
             var timers = mockStatic(TimerManager.class);
             var configs = mockStatic(GameConfig.class);
             var packets = mockStatic(PacketCreator.class);
             var life = mockStatic(LifeFactory.class)) {
            servers.when(Server::getInstance).thenReturn(server);
            timers.when(TimerManager::getInstance).thenReturn(timer);
            life.when(() -> LifeFactory.getMonster(monsterId)).thenAnswer(inv -> new Monster(monsterId, stats));

            for (int i = 0; i < 50; i++) {
                room.addMonsterSpawn(template, 1, -1);
            }
            assertEquals(50, room.getSpawnedMonstersOnMap());
            assertTrue(room.getAllMonsters().stream().allMatch(mob -> mob.getHp() == hp && mob.getMaxHp() == hp));
            Character player = character(1, mock(Client.class));
            when(player.getPartyQuest()).thenReturn(pyramid);
            room.addPlayer(player);
            Client headless = mock(BotClient.class);
            for (int i = 1; i < partySize; i++) {
                room.addPlayer(character(20_000 + i, headless));
            }
            assertEquals(1, room.getRealPlayers().size());
            assertEquals(partySize, room.getAllPlayers().size());

            room.getAllMonsters().forEach(monster -> room.killMonster(monster, null, false));
            room.respawnPyramidWave(pyramid);
            assertEquals(0, room.getSpawnedMonstersOnMap());

            time.addAndGet(1_000);
            room.respawn();
            assertEquals(target, room.getSpawnedMonstersOnMap());
            room.getAllMonsters().forEach(monster -> room.killMonster(monster, null, false));

            time.addAndGet(5_000);
            room.respawnPyramidWave(mock(Pyramid.class));
            assertEquals(0, room.getSpawnedMonstersOnMap());
            Monster obstacle = new Monster(MobId.PHARAOH_YETI_DELAYED, stats);
            obstacle.getStats().setBoss(true);
            obstacle.setPosition(template.getPosition());
            room.spawnMonster(obstacle);
            room.respawnPyramidWave(pyramid);
            assertEquals(target + 1, room.getSpawnedMonstersOnMap());
            room.getAllMonsters().forEach(monster -> room.killMonster(monster, null, false));
            time.addAndGet(5_000);
            room.respawnPyramidWave(pyramid);
            assertEquals(target, room.getSpawnedMonstersOnMap());
            assertTrue(room.getAllMonsters().stream().allMatch(mob -> mob.getHp() == hp && mob.getMaxHp() == hp));
            assertEquals(1, template.getMaxHp());

            Monster alreadyTough = new Monster(monsterId, stats);
            alreadyTough.setStartingHp(600);
            alreadyTough.setPosition(template.getPosition());
            room.spawnMonster(alreadyTough);
            assertEquals(600, alreadyTough.getMaxHp());
        }
    }

    @Test
    void pyramidSoloUsesReducedBaseMobHp() {
        MapleMap room = new MapleMap(MapId.NETTS_PYRAMID_SOLO_BASE, 0, 1, MapId.NETTS_PYRAMID, 1);
        room.setPyramidGaugeRules(new Pyramid.GaugeRules(200, 3, 1, 5, 10));
        assertEquals(500, room.getPyramidMobHp());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void pyramidPartyRefillFollowsTheRunAndSkipsTheGlobalRespawn(boolean leaveDuringWarp) {
        int firstId = 926023104;
        int nextId = firstId + 100;
        int lobbyId = 926010000;
        MapleMap first = mock(MapleMap.class);
        MapleMap reloaded = mock(MapleMap.class);
        MapleMap next = mock(MapleMap.class);
        MapleMap unowned = mock(MapleMap.class);
        when(first.getId()).thenReturn(firstId);
        when(next.getId()).thenReturn(nextId);
        when(unowned.getId()).thenReturn(firstId + 1);
        when(first.hasPyramidParticipants()).thenReturn(true);
        when(next.hasPyramidParticipants()).thenReturn(true);
        var rules = new Pyramid.GaugeRules(200, 8, 1, 7, 15);
        when(first.getPyramidGaugeRules()).thenReturn(rules);
        when(next.getPyramidGaugeRules()).thenReturn(rules);

        MapManager maps = spy(new MapManager(null, 0, 0));
        doReturn(first).when(maps).getMap(firstId);
        doReturn(next).when(maps).getMap(nextId);
        doReturn(Map.of(firstId, first, nextId, next, unowned.getId(), unowned)).when(maps).getMaps();
        maps.updateMaps();
        verify(first, never()).respawn();
        verify(next, never()).respawn();
        verify(unowned).respawn();

        Party party = mock(Party.class);
        PartyCharacter leader = mock(PartyCharacter.class);
        when(party.getLeader()).thenReturn(leader);
        Pyramid pyramid = new Pyramid(party, Pyramid.PyramidMode.HELL, firstId);
        Character player = character(1, mock(Client.class));
        when(player.getQuestStatus(29932)).thenReturn((byte) 2);
        pyramid.getParticipants().add(player);
        if (leaveDuringWarp) {
            doAnswer(call -> {
                assertFalse(Thread.holdsLock(pyramid));
                pyramid.leave(lobbyId);
                return null;
            }).when(player).changeMap(nextId, 0);
        }
        doAnswer(call -> {
            assertFalse(Thread.holdsLock(pyramid));
            return null;
        }).when(reloaded).respawnPyramidWave(pyramid);

        Server server = mock(Server.class, RETURNS_DEEP_STUBS);
        when(server.getWorld(0).getChannel(0).getMapFactory()).thenReturn(maps);
        TimerManager timer = mock(TimerManager.class);
        ScheduledFuture<?> firstTimer = mock(ScheduledFuture.class);
        ScheduledFuture<?> nextTimer = mock(ScheduledFuture.class);
        doReturn(firstTimer, nextTimer).when(timer).register(any(Runnable.class), eq(1_000L), eq(1_000L));

        try (var servers = mockStatic(Server.class);
             var timers = mockStatic(TimerManager.class);
             var provider = mockStatic(MonsterInformationProvider.class)) {
            servers.when(Server::getInstance).thenReturn(server);
            timers.when(TimerManager::getInstance).thenReturn(timer);
            provider.when(MonsterInformationProvider::getInstance).thenReturn(mock(MonsterInformationProvider.class));

            pyramid.warp(firstId);
            verify(first).respawnPyramidWave(pyramid);
            verify(first, never()).spawnMonsterOnGroundBelow(any(Monster.class), any(Point.class));
            var tick = ArgumentCaptor.forClass(Runnable.class);
            verify(timer).register(tick.capture(), eq(1_000L), eq(1_000L));
            Runnable firstTick = tick.getValue();
            for (int i = 0; i < 4; i++) {
                firstTick.run();
            }
            verify(first).respawnPyramidWave(pyramid);
            doReturn(reloaded).when(maps).getMap(firstId);
            firstTick.run();
            verify(first).respawnPyramidWave(pyramid);
            verify(reloaded).respawnPyramidWave(pyramid);

            for (int i = 5; i < 120; i++) {
                pyramid.cool();
                firstTick.run();
            }
            verify(player).changeMap(nextId, 0);
            verify(firstTimer).cancel(false);
            if (leaveDuringWarp) {
                verify(player).changeMap(lobbyId, 0);
                verify(player).setPartyQuest(null);
                verify(timer).register(any(Runnable.class), eq(1_000L), eq(1_000L));
                verify(next, never()).respawnPyramidWave(pyramid);
                verify(next, never()).spawnMonsterOnGroundBelow(any(Monster.class), any(Point.class));
                return;
            }
            // First five seconds drain 40; the next 115 seconds lose one point apiece after Cool.
            verify(player).sendPacket(argThat(p -> Arrays.equals(PacketCreator.pyramidGauge(-155).getBytes(), p.getBytes())));
            verify(next).respawnPyramidWave(pyramid);

            verify(timer, times(2)).register(tick.capture(), eq(1_000L), eq(1_000L));
            Runnable nextTick = tick.getValue();
            firstTick.run();
            for (int i = 0; i < 4; i++) {
                nextTick.run();
            }
            verify(next).respawnPyramidWave(pyramid);
            nextTick.run();
            verify(next, times(2)).respawnPyramidWave(pyramid);

            pyramid.leave(MapId.NETTS_PYRAMID);
            verify(nextTimer).cancel(false);
            nextTick.run();
            verify(next, times(2)).respawnPyramidWave(pyramid);
        }
    }

    @ParameterizedTest
    @CsvSource({
            "926010100, 926010200, 0, 1",
            "926020100, 926020300, 1, 0",
            "926021102, 926021402, 1, 1",
            "926023104, 926023504, 2, 0"
    })
    void pyramidYetisFollowTheStageClockAndOnlyRageClearsThem(int firstId, int mapId, int visible, int delayed)
            throws ReflectiveOperationException {
        MapleMap room = new MapleMap(mapId, 0, 0, MapId.NETTS_PYRAMID, 1);
        room.setPyramidGaugeRules(new Pyramid.GaugeRules(200, 1, 1, 5, 10));
        FootholdTree ground = new FootholdTree(new Point(-500, -300), new Point(500, 150));
        ground.insert(new Foothold(new Point(-460, 125), new Point(460, 125), 1));
        room.setFootholds(ground);
        Server server = mock(Server.class, RETURNS_DEEP_STUBS);
        when(server.getWorld(0).getChannel(0).getMapFactory().getMap(mapId)).thenReturn(room);
        TimerManager timer = mock(TimerManager.class);
        var clock = ArgumentCaptor.forClass(Runnable.class);
        doReturn(mock(ScheduledFuture.class)).when(timer).register(clock.capture(), eq(1_000L), eq(1_000L));
        Party party = mock(Party.class);
        when(party.getLeader()).thenReturn(mock(PartyCharacter.class));
        Pyramid pyramid = new Pyramid(party, Pyramid.PyramidMode.EASY, firstId);
        Character player = character(1, mock(Client.class));
        when(player.getMap()).thenReturn(room);
        when(player.getMapId()).thenReturn(mapId);
        when(player.getPartyQuest()).thenReturn(pyramid);
        pyramid.getParticipants().add(player);

        // Load the real WZ forms and revive links, without the global drop database.
        try (var servers = mockStatic(Server.class);
             var timers = mockStatic(TimerManager.class);
             var provider = mockStatic(MonsterInformationProvider.class)) {
            servers.when(Server::getInstance).thenReturn(server);
            timers.when(TimerManager::getInstance).thenReturn(timer);
            provider.when(MonsterInformationProvider::getInstance).thenReturn(mock(MonsterInformationProvider.class));
            pyramid.warp(mapId);
            Runnable tick = clock.getValue();
            assertFalse(pyramid.useSkill());
            assertEquals(visible, room.countMonster(MobId.PHARAOH_YETI));
            assertEquals(delayed, room.countMonster(MobId.PHARAOH_YETI_DELAYED));
            if (delayed > 0) {
                room.damageMonster(player, room.getMonsterById(MobId.PHARAOH_YETI_DELAYED), 1);
            }
            for (int second = 1; second < 90; second++) {
                tick.run();
            }
            assertEquals(delayed, room.countMonster(MobId.PHARAOH_YETI_DELAYED));
            tick.run();
            int total = visible + delayed;
            assertEquals(total, room.countMonster(MobId.PHARAOH_YETI));
            Monster yeti = room.getMonsterById(MobId.PHARAOH_YETI);
            room.damageMonster(player, yeti, 10_000);
            assertEquals(1, yeti.getHp());
            verify(player).sendPacket(argThat(p -> Arrays.equals(PacketCreator.pyramidGauge(-10).getBytes(), p.getBytes())));

            var skill = Pyramid.class.getDeclaredField("skill");
            skill.setAccessible(true);
            skill.setInt(pyramid, 1);
            yeti.setPosition(new Point(0, 128)); // movement packet slightly below the floor
            assertTrue(pyramid.useSkill());
            assertFalse(pyramid.useSkill());
            assertEquals(0, room.countMonster(MobId.PHARAOH_YETI));
            room.damageMonster(player, room.getMonsterById(MobId.PHARAOH_YETI_RECOVERING), 0);
            for (int second = 1; second < 15; second++) {
                tick.run();
            }
            assertEquals(total, room.countMonster(MobId.PHARAOH_YETI_RECOVERING));
            tick.run();
            assertEquals(total, room.countMonster(MobId.PHARAOH_YETI));
            assertEquals(total, room.getSpawnedMonstersOnMap());
            Packet extraMiss = PacketCreator.getEnergy("massacre_miss", 2);
            verify(player, never()).sendPacket(argThat(p -> Arrays.equals(extraMiss.getBytes(), p.getBytes())));

            skill.setInt(pyramid, 1);
            assertTrue(pyramid.useSkill());
            pyramid.warp(MapId.NETTS_PYRAMID);
            assertTrue(room.getAllMonsters().isEmpty());
            Pyramid nextRun = new Pyramid(party, Pyramid.PyramidMode.EASY, firstId);
            nextRun.getParticipants().add(player);
            when(player.getPartyQuest()).thenReturn(nextRun);
            nextRun.warp(mapId);
            for (int second = 0; second < 90; second++) {
                tick.run(); // the previous run's callback cannot advance or repopulate this room
            }
            assertEquals(visible, room.countMonster(MobId.PHARAOH_YETI));
            assertEquals(total, room.getSpawnedMonstersOnMap());
            nextRun.leave(926010000);
            assertTrue(room.getAllMonsters().isEmpty());
        }
    }

    @Test
    void botOnlyMapBatchesStatUpdatesOnDemand() {
        MapleMap map = new MapleMap(100000000, 0, 1, 100000000, 1);
        map.setOnFirstUserEnter("");
        map.setOnUserEnter("");
        Character bot = character(20_001, mock(BotClient.class));
        ThreadManager threadManager = mock(ThreadManager.class);
        TimerManager timer = mock(TimerManager.class);
        ScheduledFuture<?> task = mock(ScheduledFuture.class);
        var submissions = new ArrayDeque<Runnable>();
        var scheduled = new ArrayDeque<Runnable>();
        var applied = new ArrayList<Integer>();
        doAnswer(call -> {
            submissions.addLast(call.getArgument(0));
            return null;
        }).when(threadManager).newTask(any(Runnable.class));
        doReturn(task).when(timer).register(any(Runnable.class), anyLong(), anyLong());
        when(timer.schedule(any(Runnable.class), eq(200L))).thenAnswer(call -> {
            scheduled.addLast(call.getArgument(0));
            return task;
        });

        try (var servers = mockStatic(Server.class);
             var threads = mockStatic(ThreadManager.class);
             var timers = mockStatic(TimerManager.class);
             var configs = mockStatic(GameConfig.class);
             var packets = mockStatic(PacketCreator.class)) {
            Server server = mock(Server.class);
            when(server.getWorld(0)).thenReturn(mock(World.class));
            servers.when(Server::getInstance).thenReturn(server);
            threads.when(ThreadManager::getInstance).thenReturn(threadManager);
            timers.when(TimerManager::getInstance).thenReturn(timer);

            map.addPlayer(bot);
            verify(timer, never()).register(any(Runnable.class), eq(200L), eq(200L));
            assertTrue(submissions.isEmpty());
            assertTrue(scheduled.isEmpty());

            map.registerCharacterStatUpdate(() -> {
                applied.add(1);
                map.registerCharacterStatUpdate(() -> applied.add(3));
            });
            map.registerCharacterStatUpdate(() -> applied.add(2));
            assertTrue(scheduled.isEmpty(), "registering an HP callback must not enter the timer queue");
            assertEquals(1, submissions.size());
            submissions.removeFirst().run();
            assertEquals(1, scheduled.size());

            scheduled.removeFirst().run();
            assertEquals(List.of(1, 2), applied);
            assertEquals(1, scheduled.size());
            scheduled.removeFirst().run();
            assertEquals(List.of(1, 2, 3), applied);
            assertTrue(scheduled.isEmpty());
            assertTrue(submissions.isEmpty());

            map.registerCharacterStatUpdate(() -> applied.add(4));
            submissions.removeFirst().run();
            map.dispose();
            scheduled.removeFirst().run();
            assertEquals(List.of(1, 2, 3), applied);
            assertTrue(scheduled.isEmpty());
        }
    }

    @Test
    void delayedLootSchedulesOnlyTheNextDeadlineAndCancelsOnDispose() {
        MapleMap map = new MapleMap(100000000, 0, 1, 100000000, 1);
        map.setOnFirstUserEnter("");
        map.setOnUserEnter("");
        Character bot = character(20_001, mock(BotClient.class));
        TimerManager timer = mock(TimerManager.class);
        record Wake(Runnable action, long delay, ScheduledFuture<?> future) {}
        var wakes = new ArrayDeque<Wake>();
        var dropped = new ArrayList<Integer>();
        var now = new AtomicLong(10_000L);
        when(timer.schedule(any(Runnable.class), anyLong())).thenAnswer(call -> {
            ScheduledFuture<?> future = mock(ScheduledFuture.class);
            wakes.addLast(new Wake(call.getArgument(0), call.getArgument(1), future));
            return future;
        });

        try (var servers = mockStatic(Server.class);
             var timers = mockStatic(TimerManager.class);
             var configs = mockStatic(GameConfig.class);
             var packets = mockStatic(PacketCreator.class)) {
            Server server = mock(Server.class);
            when(server.getWorld(0)).thenReturn(mock(World.class));
            when(server.getCurrentTime()).thenAnswer(call -> now.get());
            servers.when(Server::getInstance).thenReturn(server);
            timers.when(TimerManager::getInstance).thenReturn(timer);
            configs.when(() -> GameConfig.getServerBoolean("use_spawn_loot_on_animation")).thenReturn(true);
            configs.when(() -> GameConfig.getServerLong("update_interval")).thenReturn(100L);

            map.scheduleMobItemDrop(() -> dropped.add(0), 1_000);
            map.addPlayer(bot);
            verify(timer, never()).register(any(Runnable.class), eq(200L), eq(200L));
            assertTrue(wakes.isEmpty());

            map.scheduleMobItemDrop(() -> dropped.add(3), 3_000);
            Wake stale = wakes.removeFirst();
            assertEquals(3_000, stale.delay());
            map.scheduleMobItemDrop(() -> dropped.add(1), 1_000);
            map.scheduleMobItemDrop(() -> dropped.add(2), 2_000);
            verify(stale.future()).cancel(false);
            assertEquals(1, wakes.size());
            Wake first = wakes.removeFirst();
            assertEquals(1_000, first.delay());

            now.set(10_999);
            stale.action().run();
            assertTrue(dropped.isEmpty());
            first.action().run();
            assertTrue(dropped.isEmpty());
            Wake afterClockTick = wakes.removeFirst();
            assertEquals(100, afterClockTick.delay());
            now.set(11_099);
            afterClockTick.action().run();
            assertEquals(List.of(1), dropped);

            Wake second = wakes.removeFirst();
            now.set(13_000);
            second.action().run();
            assertEquals(List.of(1, 2, 3), dropped);
            assertTrue(wakes.isEmpty());

            map.scheduleMobItemDrop(() -> dropped.add(4), 1_000);
            Wake disposed = wakes.removeFirst();
            map.dispose();
            verify(disposed.future()).cancel(false);
            now.set(14_000);
            disposed.action().run();
            assertEquals(List.of(1, 2, 3), dropped);
            assertTrue(wakes.isEmpty());
        }
    }

    private static Character character(int id, Client client) {
        Character chr = mock(Character.class);
        when(chr.getId()).thenReturn(id);
        when(chr.getObjectId()).thenReturn(id);
        when(chr.getPosition()).thenReturn(new Point());
        when(chr.getClient()).thenReturn(client);
        when(chr.getPets()).thenReturn(new Pet[3]);
        when(chr.getType()).thenReturn(MapObjectType.PLAYER);
        return chr;
    }
}
