var status = -1;
var leatherId = 4001261;
var leatherCost = 1;
var costText = "#r" + leatherCost + " 个#z" + leatherId + "##k";
var itemids = Array(2040728, 2040729, 2040730, 2040731, 2040732, 2040733, 2040734, 2040735, 2040736, 2040737, 2040738, 2040739);

function start() {
    action(1, 0, 0);
}

function action(mode, type, selection) {
    if (mode != 1) {
        cm.dispose();
        return;
    }
    status++;
    if (status == 0) {
        cm.sendSimple("你好，#h0#。用 " + costText + " 就能换 1 张蝙蝠怪的鞋子卷轴。\r\n\r\n#b#L1#查看可兑换的卷轴#l#k");
    } else if (status == 1) {
        var selStr = "每张卷轴需要 " + costText + "。点击卷轴即可兑换。\r\n\r\n#b";
        for (var i = 0; i < itemids.length; i++) {
            selStr += "#L" + i + "##i" + itemids[i] + "##z" + itemids[i] + "# ×1（需 " + leatherCost + " 个碎片）#l\r\n";
        }
        cm.sendSimple(selStr);
    } else if (status == 2) {
        var scrollId = itemids[selection];
        var scrollText = "1 张#b#z" + scrollId + "##k";
        var requirement = "兑换 " + scrollText + " 需要 " + costText + "。";
        var owned = cm.getItemQuantity(leatherId);
        if (!cm.canHold(scrollId, 1)) {
            cm.sendOk("背包空间不足，请在消耗栏腾出 1 格。\r\n" + requirement);
        } else if (owned < leatherCost) {
            cm.sendOk(requirement + "\r\n你有 " + owned + " 个碎片，还差 #r" + (leatherCost - owned) + " 个#k。");
        } else {
            cm.gainItem(leatherId, -leatherCost);
            cm.gainItem(scrollId, 1);
            cm.sendOk("你用 " + costText + " 换到了 " + scrollText + "。");
        }
        cm.dispose();
    }
}
