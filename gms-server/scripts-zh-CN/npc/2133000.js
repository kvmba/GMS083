/*
    This file is part of the HeavenMS MapleStory Server
    Copyleft (L) 2016 - 2019 RonanLana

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

/**
 * @author: Ronan
 * @npc: Ellin
 * @map: 300030100 - Deep Fairy Forest
 * @func: Ellin PQ
 */

var status = 0;
var em = null;

function start() {
    status = -1;
    action(1, 0, 0);
}

function action(mode, type, selection) {
    if (mode == -1) {
        cm.dispose();
    } else {
        if (mode == 0 && status == 0) {
            cm.dispose();
            return;
        }
        if (mode == 1) {
            status++;
        } else {
            status--;
        }

        if (status == 0) {
            em = cm.getEventManager("EllinPQ");
            if (em == null) {
                cm.sendOk("暂时无法进入毒雾森林，请稍后再试。");
                cm.dispose();
                return;
            } else if (cm.isUsingOldPqNpcStyle()) {
                action(1, 0, 0);
                return;
            }

            cm.sendSimple("#e#b<组队任务：毒雾森林>#k#n" + em.getProperty("party")
                + "\r\n\r\n毒雾正在森林里蔓延。你愿意和伙伴们一起帮我净化森林吗？准备好后，请#b队长#k来找我。"
                + "\r\n#b#L0#进入毒雾森林#l"
                + "\r\n#L1#" + (cm.getPlayer().isRecvPartySearchInviteEnabled() ? "关闭" : "开启") + "组队搜索邀请#l"
                + "\r\n#L2#了解任务详情#l"
                + "\r\n#L3#兑换奖励#l#k");
        } else if (status == 1) {
            if (selection == 0) {
                if (cm.getParty() == null) {
                    cm.sendOk("请先创建或加入一支队伍，再由队长来找我。");
                    cm.dispose();
                } else if (!cm.isLeader()) {
                    cm.sendOk("请让队长来找我，我会送你们进入毒雾森林。");
                    cm.dispose();
                } else {
                    var eli = em.getEligibleParty(cm.getParty());
                    if (eli.size() > 0) {
                        if (!em.startInstance(cm.getParty(), cm.getPlayer().getMap(), 1)) {
                            cm.sendOk("这个频道已经有队伍进入毒雾森林了。请稍等一会儿，或换个频道再试。");
                        }
                    } else {
                        cm.sendOk("请让参加任务的队员都到这里集合，再确认人数、等级和职业是否符合要求。" + em.getProperty("party")
                            + "\r\n\r\n人手不够的话，可以试试#b组队搜索#k。");
                    }

                    cm.dispose();
                }
            } else if (selection == 1) {
                var psState = cm.getPlayer().toggleRecvPartySearchInvite();
                cm.sendOk("已#b" + (psState ? "开启" : "关闭") + "#k组队搜索邀请。想更改设置时，随时来找我吧。");
                cm.dispose();
            } else if (selection == 2) {
                cm.sendOk("#e#b<组队任务：毒雾森林>#k#n\r\n请大家合力清除荆棘，穿过迷宫，救出中毒的森林矮人。记得在时限内赶到祭坛，打败石头人！"
                    + "\r\n\r\n如果捡到了#b#t4001164##k，等队友都到了森林出口，再把它丢进#b喷泉#k。这样大家都能获得额外经验，离开时还能领到一块#b#t4001198##k。");
                cm.dispose();
            } else {
                cm.sendSimple("带来 10 块#b#t4001198##k，就能兑换一副耳环，也可以升级已有的耳环。"
                    + "\r\n#b#L0#兑换#t1032060##l"
                    + "\r\n#L1#将#t1032060#升级为#t1032061##l#k");
            }
        } else if (status == 2) {
            if (selection == 0) {
                if (!cm.haveItem(1032060) && cm.haveItem(4001198, 10)) {
                    cm.gainItem(1032060, 1);
                    cm.gainItem(4001198, -10);
                    cm.dispose();
                } else {
                    cm.sendOk("兑换#b#t1032060##k需要 10 块#b#t4001198##k。已经有这副耳环的话，就不能重复兑换了。");
                    cm.dispose();
                }
            } else if (selection == 1) {
                if (cm.haveItem(1032060) && !cm.haveItem(1032061) && cm.haveItem(4001198, 10)) {
                    cm.gainItem(1032060, -1);
                    cm.gainItem(1032061, 1);
                    cm.gainItem(4001198, -10);
                    cm.dispose();
                } else {
                    cm.sendOk("请带上#b#t1032060##k和 10 块#b#t4001198##k来升级。已经有#b#t1032061##k的话，就不能重复升级了。");
                    cm.dispose();
                }
            }
        }
    }
}
