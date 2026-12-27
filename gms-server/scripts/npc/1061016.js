var status = -1;
var leatherId = 4001261;
var leatherCost = 1;
var costText = "#r" + leatherCost + " #z" + leatherId + "##k";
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
        cm.sendSimple("Hello, #h0#. You can trade " + costText + " for 1 Balrog scroll.\r\n\r\n#b#L1#View scrolls#l#k");
    } else if (status == 1) {
        var selStr = "Each scroll costs " + costText + ". Click a scroll to trade.\r\n\r\n#b";
        for (var i = 0; i < itemids.length; i++) {
            selStr += "#L" + i + "##i" + itemids[i] + "##z" + itemids[i] + "# x1 (cost: " + leatherCost + " piece)#l\r\n";
        }
        cm.sendSimple(selStr);
    } else if (status == 2) {
        var scrollId = itemids[selection];
        var scrollText = "1 #b#z" + scrollId + "##k";
        var requirement = scrollText + " costs " + costText + ".";
        var owned = cm.getItemQuantity(leatherId);
        if (!cm.canHold(scrollId, 1)) {
            cm.sendOk("Please free up 1 slot in your Use inventory.\r\n" + requirement);
        } else if (owned < leatherCost) {
            cm.sendOk(requirement + "\r\nYou have " + owned + " and need #r" + (leatherCost - owned) + " more#k.");
        } else {
            cm.gainItem(leatherId, -leatherCost);
            cm.gainItem(scrollId, 1);
            cm.sendOk("You traded " + costText + " for " + scrollText + ".");
        }
        cm.dispose();
    }
}
