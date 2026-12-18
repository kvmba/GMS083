/**
 * @author: Ronan
 * @npc: Ellin
 * @map: Ellin PQ
 * @func: Ellin PQ Coordinator
 */

var status = 0;
var mapid;
var exitPrompt = "\r\n\r\n确定要#r放弃任务#k，前往森林出口吗？";

function start() {
    mapid = cm.getPlayer().getMapId();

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
            if (mapid == 930000700 || (mapid == 930000600 && cm.getEventInstance()?.isEventCleared())) {
                cm.sendYesNo("毒雾终于散了！谢谢你们救了这片森林！如果捡到了#b#t4001164##k，记得把它丢进出口处的喷泉里。"
                    + "\r\n\r\n要我现在送你去森林出口吗？");
                return;
            }

            var ellinStr = ellinMapMessage(mapid);

            if (mapid == 930000000) {
                cm.sendNext(ellinStr);
            } else if (mapid == 930000300) {
                var eim = cm.getEventInstance();

                if (eim.getIntProperty("statusStg4") == 0) {
                    eim.showClearEffect(cm.getMap().getId());
                    eim.setIntProperty("statusStg4", 1);
                }

                cm.sendNext(ellinStr);
            } else if (mapid == 930000400) {
                if (cm.haveItem(4001169, 20)) {
                    if (cm.isEventLeader()) {
                        cm.sendNext("太好了，20 颗#b#t4001169##k都集齐了！我这就带大家去森林空地。");
                    } else {
                        cm.sendOk("你已经集齐了 20 颗#b#t4001169##k！请把它们交给队长，让队长来找我。");
                        cm.dispose();

                    }
                } else {
                    if (cm.getEventInstance().gridCheck(cm.getPlayer()) != 1) {
                        cm.sendNext(ellinStr);

                        cm.getEventInstance().gridInsert(cm.getPlayer(), 1);
                        status = -1;
                    } else {
                        var mobs = cm.getMap().countMonsters();

                        if (mobs > 0) {
                            if (!cm.haveItem(2270004)) {
                                if (cm.canHold(2270004, 10)) {
                                    cm.gainItem(2270004, 10);
                                    cm.sendOk("给你 10 颗#b#t2270004##k。等#o9300175#的生命值#r低于 40%#k时，就用珠子捕捉它。用完了再来找我吧。");
                                    cm.dispose();

                                } else {
                                    cm.sendOk("请先在背包的#b消耗栏#k里腾出空间，再来领取#t2270004#。");
                                    cm.dispose();

                                }
                            } else {
                                cm.sendYesNo(ellinStr + exitPrompt);
                            }
                        } else {
                            cm.sendYesNo("这里已经没有#o9300175#了。请把#b#t4001169##k交给队长，凑齐 20 颗后让队长来找我。" + exitPrompt);
                        }
                    }
                }
            } else {
                cm.sendYesNo(ellinStr + exitPrompt);
            }
        } else if (status == 1) {
            if (mapid == 930000000) {
            } else if (mapid == 930000300) {
                cm.getEventInstance().warpEventTeam(930000400);
            } else if (mapid == 930000400) {
                if (cm.haveItem(4001169, 20) && cm.isEventLeader()) {
                    cm.gainItem(4001169, -20);
                    cm.getEventInstance().warpEventTeam(930000500);
                } else {
                    cm.warp(930000800, 0);
                }
            } else {
                cm.warp(930000800, 0);
            }

            cm.dispose();
        }
    }
}

function ellinMapMessage(mapid) {
    switch (mapid) {
        case 930000000:
            return "欢迎来到毒雾森林！准备好了，就和队友一起穿过下方的传送门吧。";

        case 930000010:
            return "这里是毒雾森林的入口。越往里走，毒雾就越浓，千万要小心。";

        case 930000100:
            return "前面的路被#b#o9300172##k堵住了。消灭这里所有的怪物，我们才能继续前进。";

        case 930000200:
            return "荆棘挡住了去路！把#b#o9300173##k引到#b泉水#k上方再消灭，让它身上的#t4001161#落进水里。"
                + "\r\n捡起#b#t4001162##k，丢在荆棘下。这样做 4 次，就能清除荆棘。";

        case 930000300:
            return "你终于找到我了！快跟我来，我带大家走出迷宫。";

        case 930000400:
            return "这些#b#o9300175##k只是中了毒，千万别打死它们！先削弱它们，等生命值#r低于 40%#k时，再用#b#t2270004##k捕捉。"
                + "\r\n每救下一只，就能得到一颗#b#t4001169##k。凑齐 20 颗后，请队长把珠子交给我。";

        case 930000600:
            return "毒雾就是从这座祭坛冒出来的！把#b#t4001163##k放在祭坛上，准备迎战石头人！"
                + "\r\n如果石头人掉落了#b#t4001164##k，记得捡起来。战斗结束后，队长可以通过右边的传送门带大家离开。";

    }
}
