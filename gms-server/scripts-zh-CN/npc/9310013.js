const BotClient = Java.type("org.gms.client.BotClient");
const HostHooks = Java.type("org.gms.extension.runtime.HostHooks");

function start() {
    if (!canReturn()) {
        cm.sendOk("我这趟航班只往返于#b勇士部落#k和#b上海外滩#k。我查了去程的乘客名单，没找到你的名字，没法帮你办理返程手续。\r\n\r\n请到#b上海外滩#k找#b导游妮妮#k，她会送你回出发地。");
        cm.dispose();
        return;
    }
    cm.sendYesNo("又见面啦！上海玩得开心吗？飞回#b勇士部落#k的航班就要起飞了，返程票价是#r2000金币#k。现在登机吗？");
}

function canReturn() {
    return cm.getMapId() == 701000100
        && !(cm.getClient() instanceof BotClient) && !HostHooks.isArtificial(cm.getPlayer())
        && cm.getPlayer().peekSavedLocation("SHANGHAI_FLIGHT") == 102000000;
}

function action(mode) {
    if (mode != 1 || !canReturn()) {
        cm.dispose();
        return;
    }
    if (cm.getMeso() < 2000) {
        cm.sendOk("返程票价是#r2000金币#k。你的名字还在名单上，攒够了再来找我吧！");
    } else {
        cm.warp(102000000);
        if (cm.getMapId() == 102000000) {
            cm.gainMeso(-2000);
        }
    }
    cm.dispose();
}
