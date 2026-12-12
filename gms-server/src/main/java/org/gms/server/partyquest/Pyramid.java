/*
    This file is part of the OdinMS Maple Story Server
    Copyright (C) 2008 Patrick Huy <patrick.huy@frz.cc>
               Matthias Butz <matze@odinms.de>
               Jan Christian Meyer <vimes@odinms.de>

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as
    published by the Free Software Foundation version 3 as published by
    the Free Software Foundation. You may not use, modify or distribute
    this program under any other version of the GNU Affero General Public
    License.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/

package org.gms.server.partyquest;

import org.gms.client.Character;
import org.gms.client.Client;
import org.gms.constants.id.ItemId;
import org.gms.constants.id.MapId;
import org.gms.net.packet.Packet;
import org.gms.net.server.Server;
import org.gms.net.server.world.Party;
import org.gms.server.ItemInformationProvider;
import org.gms.server.StatEffect;
import org.gms.server.TimerManager;
import org.gms.server.maps.MapleMap;
import org.gms.server.quest.Quest;
import org.gms.util.PacketCreator;

import java.util.concurrent.ScheduledFuture;

/**
 * @author kevintjuh93
 */
public class Pyramid extends PartyQuest {
    private static final long STAGE_TICK_MS = 1_000;
    private static final int PARTY_RESPAWN_SECONDS = 5;
    private static final int[] KILL_REWARD_THRESHOLDS = {250, 500, 1_000, 1_500, 2_000, 2_500, 3_000};
    private static final int PROTECTOR_OF_PHARAOH_QUEST = 29932;
    private static final int PROTECTOR_OF_PHARAOH_INFO = 7760;
    private static final int PROTECTOR_OF_PHARAOH_NPC = 9000066;
    private static final int PROTECTOR_OF_PHARAOH_REQUIRED_KILLS = 50000;

    public enum PyramidMode {
        EASY(0), NORMAL(1), HARD(2), HELL(3);
        int mode;

        PyramidMode(int mode) {
            this.mode = mode;
        }

        public int getMode() {
            return mode;
        }
    }

    public record GaugeRules(int total, int decrease, int hitAdd, int coolAdd, int missSub) {}

    private final int firstMapId;
    private final PyramidMode mode;
    private final PyramidYetis yetis = new PyramidYetis();
    private int kill, miss, cool, exp, skill;
    private byte rank, stage, buffcount;
    private int gauge;
    private GaugeRules gaugeRules;
    private int stageSeconds;
    private ScheduledFuture<?> stageTimer;
    private int pendingLeaveMap = MapId.NONE;

    public Pyramid(Party party, PyramidMode mode, int mapid) {
        super(party);
        this.mode = mode;
        this.firstMapId = mapid;
        for (Character chr : getParticipants()) {
            chr.setPartyQuest(this);
        }
    }

    private void tickStage(int mapId, int duration) {
        int destination = MapId.NONE;
        boolean refill;
        synchronized (this) {
            if (stageTimer == null || mapId != firstMapId + stage * 100) {
                return;
            }

            stageSeconds++;
            gauge = Math.max(0, gauge - gaugeRules.decrease());
            if (gauge == 0) {
                broadcastGauge();
                destination = MapId.NETTS_PYRAMID;
            } else if (stageSeconds == duration) {
                stage++;
                destination = stage == 5 ? MapId.NETTS_PYRAMID : mapId + 100;
            }
            if (destination != MapId.NONE) {
                stopStageTimer();
            }
            refill = MapId.isPartyNettsPyramid(mapId) && stageSeconds % PARTY_RESPAWN_SECONDS == 0;
        }

        // Combat calls into the quest while holding a monster lock; map operations stay outside this monitor.
        if (destination != MapId.NONE) {
            warp(destination);
        } else {
            yetis.tick(mapId);
            if (refill) {
                getRoom(mapId).respawnPyramidWave(this);
            }
        }
    }

    public void kill() {
        recordKill(false);
    }

    public void cool() {
        recordKill(true);
    }

    private void recordKill(boolean coolHit) {
        int blessingId;
        synchronized (this) {
            if (stageTimer == null || gauge == 0) {
                return;
            }
            gauge = Math.min(gaugeRules.total(), gauge + (coolHit ? gaugeRules.coolAdd() : gaugeRules.hitAdd()));
            if (coolHit) {
                broadcastInfo("cool", ++cool);
            } else {
                broadcastInfo("hit", ++kill);
            }
            broadcastGauge();
            recordProtectorOfPharaohKill();
            blessingId = unlockKillReward();
        }

        if (blessingId != 0) {
            StatEffect blessing = ItemInformationProvider.getInstance().getItemEffect(blessingId);
            for (Character chr : getParticipants()) {
                blessing.applyTo(chr);
            }
        }
    }

    public synchronized void miss() {
        if (stageTimer == null || gauge == 0) {
            return;
        }
        gauge = Math.max(0, gauge - gaugeRules.missSub());
        broadcastInfo("miss", ++miss);
        broadcastGauge();
    }

    private void startStage(int mapId, int stageIndex, GaugeRules rules) {
        gauge = gaugeRules == null ? rules.total() : Math.min(gauge, rules.total());
        gaugeRules = rules;
        stage = (byte) stageIndex;
        stageSeconds = 0;

        int duration = stageDuration(stageIndex);
        broadcastInfo("party", getParticipants().size() > 1 ? 1 : 0);
        broadcastInfo("hit", kill);
        broadcastInfo("miss", miss);
        broadcastInfo("cool", cool);
        broadcastInfo("skill", skill);
        broadcastInfo("laststage", stage);
        broadcastGauge();
        broadcast(PacketCreator.getClock(duration));
        stageTimer = TimerManager.getInstance().register(() -> tickStage(mapId, duration), STAGE_TICK_MS, STAGE_TICK_MS);
    }

    private MapleMap getRoom(int mapId) {
        // A loaded room can be replaced by the map reload command during the run.
        return Server.getInstance().getWorld(world).getChannel(channel).getMapFactory().getMap(mapId);
    }

    private static int stageDuration(int stageIndex) {
        return stageIndex == 0 ? 120 : 180;
    }

    private static boolean isStageOffset(int offset) {
        return offset >= 0 && offset <= 400 && offset % 100 == 0;
    }

    public void sendEntryClock(Client client, int mapId) {
        int stageOffset = mapId - firstMapId;
        if (isStageOffset(stageOffset)) {
            // The v83 field update expects a clock as soon as the client loads this room.
            client.sendPacket(PacketCreator.getClock(stageDuration(stageOffset / 100)));
        }
    }

    public void warp(int mapId) {
        int stageOffset = mapId - firstMapId;
        boolean nextStageMap = isStageOffset(stageOffset);
        MapleMap room = nextStageMap ? getRoom(mapId) : null;
        GaugeRules rules = nextStageMap ? room.getPyramidGaugeRules() : null;
        if (nextStageMap && rules == null) {
            throw new IllegalStateException("Missing Pyramid gauge data for map " + mapId);
        }

        synchronized (this) {
            stopStageTimer();
        }
        yetis.clear();
        for (Character chr : getParticipants()) {
            chr.changeMap(mapId, 0);
            if (!nextStageMap) {
                chr.setPartyQuest(null);
            }
        }
        if (nextStageMap) {
            int stageIndex = stageOffset / 100;
            int leaveMap;
            // Serialize spawning with leave/clear, but never hold the gauge lock during map work.
            synchronized (yetis) {
                synchronized (this) {
                    leaveMap = pendingLeaveMap;
                    pendingLeaveMap = MapId.NONE;
                    if (leaveMap == MapId.NONE) {
                        startStage(mapId, stageIndex, rules);
                    }
                }
                if (leaveMap == MapId.NONE) {
                    yetis.start(room, stageIndex);
                }
            }
            if (leaveMap != MapId.NONE) {
                warpOut(leaveMap);
            } else if (MapId.isPartyNettsPyramid(mapId)) {
                room.respawnPyramidWave(this);
            }
        }
    }

    public void leave(int mapId) {
        synchronized (this) {
            if (stageTimer == null) {
                // A stage change is already moving the party. Let it process the exit after the moves.
                pendingLeaveMap = mapId;
                return;
            }
            stopStageTimer();
        }
        warpOut(mapId);
    }

    private void warpOut(int mapId) {
        yetis.clear();
        for (Character chr : getParticipants()) {
            chr.setPartyQuest(null);
            chr.changeMap(mapId, 0);
        }
    }

    private void stopStageTimer() {
        if (stageTimer != null) {
            stageTimer.cancel(false);
            stageTimer = null;
        }
    }

    private void broadcastInfo(String info, int amount) {
        broadcast(PacketCreator.getEnergy("massacre_" + info, amount));
    }

    private void broadcastGauge() {
        // The v83 client draws total - elapsed * decrease + offset using the current room's clock.
        int offset = gauge - gaugeRules.total() + stageSeconds * gaugeRules.decrease();
        broadcast(PacketCreator.pyramidGauge(offset));
    }

    private void broadcast(Packet packet) {
        for (Character chr : getParticipants()) {
            chr.sendPacket(packet);
        }
    }

    public boolean useSkill() {
        int mapId;
        synchronized (this) {
            if (stageTimer == null || gauge == 0 || skill < 1) {
                return false;
            }
            broadcastInfo("skill", --skill);
            mapId = firstMapId + stage * 100;
        }
        yetis.applyRage(mapId);
        return true;
    }

    private void recordProtectorOfPharaohKill() {
        for (Character chr : getParticipants()) {
            if (chr.getQuestStatus(PROTECTOR_OF_PHARAOH_QUEST) == 2) {
                continue;
            }
            if (chr.getQuestStatus(PROTECTOR_OF_PHARAOH_QUEST) != 1) {
                Quest.getInstance(PROTECTOR_OF_PHARAOH_QUEST).forceStart(chr, PROTECTOR_OF_PHARAOH_NPC);
            }

            int progress;
            try {
                progress = Integer.parseInt(chr.getQuest(Quest.getInstance(PROTECTOR_OF_PHARAOH_INFO)).getProgress(0));
            } catch (NumberFormatException nfe) {
                progress = 0;
            }
            if (progress < PROTECTOR_OF_PHARAOH_REQUIRED_KILLS) {
                chr.setQuestProgress(PROTECTOR_OF_PHARAOH_QUEST, PROTECTOR_OF_PHARAOH_INFO, Integer.toString(progress + 1));
            }
        }
    }

    private int unlockKillReward() {
        if (buffcount == KILL_REWARD_THRESHOLDS.length || kill + cool < KILL_REWARD_THRESHOLDS[buffcount]) {
            return 0;
        }
        if (++buffcount > 1) {
            broadcastInfo("skill", ++skill);
        }
        return switch (buffcount) {
            case 1 -> ItemId.PHARAOHS_BLESSING_1;
            case 2 -> ItemId.PHARAOHS_BLESSING_2;
            case 3 -> ItemId.PHARAOHS_BLESSING_3;
            case 5 -> ItemId.PHARAOHS_BLESSING_4;
            default -> 0;
        };
    }

    public void sendScore(Character chr) {
        if (exp == 0) {
            int totalkills = (kill + cool);
            if (stage == 5) {
                if (totalkills >= 3000) {
                    rank = 0;
                } else if (totalkills >= 2000) {
                    rank = 1;
                } else if (totalkills >= 1500) {
                    rank = 2;
                } else if (totalkills >= 500) {
                    rank = 3;
                } else {
                    rank = 4;
                }
            } else {
                if (totalkills >= 2000) {
                    rank = 3;
                } else {
                    rank = 4;
                }
            }

            if (rank == 0) {
                exp = (60500 + (5500 * mode.getMode()));
            } else if (rank == 1) {
                exp = (55000 + (5000 * mode.getMode()));
            } else if (rank == 2) {
                exp = (46750 + (4250 * mode.getMode()));
            } else if (rank == 3) {
                exp = (22000 + (2000 * mode.getMode()));
            }

            exp += ((kill * 2) + (cool * 10));
        }
        chr.sendPacket(PacketCreator.pyramidScore(rank, exp));
        chr.gainExp(exp, true, true);
    }
}


