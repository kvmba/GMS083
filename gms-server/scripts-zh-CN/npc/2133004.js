var status = -1;

function start() {
    action(1, 0, 0);
}

function action(mode, type, selection) {
    if (mode <= 0) {
        cm.dispose();
    } else {
        
        if (mode == 1) {
            status++;
        } else {
            status--;
        }

        if (status == 0) {
            if (!cm.haveItem(4001163)) {
                cm.sendYesNo("上面的箱子里藏着一块#b#t4001163##k。把它带来给我看看，我就带大家去祭坛。"
                    + "\r\n\r\n确定要#r放弃任务#k，前往森林出口吗？");
            } else if (!cm.isEventLeader()) {
                cm.sendYesNo("你找到了#b#t4001163##k！要我带大家去祭坛吗？");
            } else {
                cm.sendNext("太好了，你找到了#b#t4001163##k！跟我来，我带大家去祭坛。");
            }
        } else if (status == 1) {
            if (!cm.haveItem(4001163)) {
                cm.warp(930000800, 0);
            } else {
                cm.getEventInstance().warpEventTeam(930000600);
            }

            cm.dispose();
        } else {
            cm.dispose();
        }
    }
}
