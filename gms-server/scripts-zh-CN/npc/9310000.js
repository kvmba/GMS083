const BotClient = Java.type("org.gms.client.BotClient");
const HostHooks = Java.type("org.gms.extension.runtime.HostHooks");

function start() {
    cm.sendYesNo("嘿，我是#b驾驶员 洪#k！飞往#b上海外滩#k的航班就要起飞了。单程票价是#r2000金币#k，回程时到#b上海城市广场#k找我就行。现在登机吗？");
}

function action(mode) {
    if (mode != 1 || cm.getMapId() != 102000000
            || cm.getClient() instanceof BotClient || HostHooks.isArtificial(cm.getPlayer())) {
        cm.dispose();
        return;
    }
    if (cm.getMeso() < 2000) {
        cm.sendOk("这趟航班的票价是#r2000金币#k。攒够了再来找我吧！");
    } else {
        cm.getPlayer().saveLocation("SHANGHAI_FLIGHT");
        cm.warp(701000000);
        if (cm.getMapId() == 701000000) {
            cm.gainMeso(-2000);
        } else {
            cm.getPlayer().getSavedLocation("SHANGHAI_FLIGHT");
        }
    }
    cm.dispose();
}
