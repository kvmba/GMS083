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
package org.gms.constants.game;

public final class ExpTable {
    // Indexed by current level. Keep in sync with the client EXP table.
    private static final int[] exp = {
            15, 15, 34, 57, 92, 135, 372, 560, 840, 1144, // 0-9
            1242, 1573, 2144, 2800, 3640, 4700, 5893, 7360, 9144, 11120, // 10-19
            13477, 16268, 19320, 22880, 27008, 31477, 36600, 42444, 48720, 55813, // 20-29
            63800, 75000, 85591, 97491, 110265, 124522, 140397, 157351, 176119, 196851, // 30-39
            218896, 241148, 265354, 290710, 318183, 347902, 378936, 413316, 448395, 485896, // 40-49
            526135, 554768, 584958, 616791, 650358, 685750, 723067, 762416, 803906, 847580, // 50-59
            893782, 942421, 993706, 1047783, 1104801, 1164922, 1228316, 1295158, 1365638, 1439954, // 60-69
            1518313, 1600819, 1687810, 1779526, 1876227, 1978182, 2085677, 2199013, 2318507, 2444493, // 70-79
            2577325, 2717375, 2865035, 3020718, 3184860, 3357920, 3540384, 3732762, 3935591, 4149442, // 80-89
            4374912, 4612633, 4863270, 5127525, 5406139, 5699889, 6009600, 6336138, 6680417, 7043402, // 90-99
            7426109, 7829609, 8255032, 8703568, 9176473, 9675073, 10200760, 10755009, 11339371, 11955480, // 100-109
            12605062, 13289936, 14012019, 14773331, 15576005, 16422287, 17314547, 18255281, 19247123, 20292850, // 110-119
            21395389, 22526063, 23716408, 24969569, 26288854, 27677749, 29139920, 30679228, 32299735, 34005720, // 120-129
            35801682, 37692363, 39682746, 41778086, 43983905, 46306021, 48750555, 51323951, 54032993, 56884815, // 130-139
            59886936, 63047262, 66374116, 69876260, 73611075, 77443786, 81529088, 85829573, 90356556, 95121947, // 140-149
            100138279, 105499055, 111146652, 117096408, 123364480, 129967887, 136924559, 144253383, 151974258, 160108141, // 150-159
            168677113, 177704432, 187214566, 197233415, 207788116, 218907292, 230621134, 242961424, 255961646, 269657071, // 160-169
            284084850, 299284123, 315296118, 332164266, 349934315, 368654460, 388375466, 409150811, 431036825, 454092851, // 170-179
            478381395, 503968307, 530922944, 559318374, 589231559, 620743574, 653939820, 688910257, 725749646, 764557808, // 180-189
            805439887, 848506646, 893874754, 941667107, 992013160, 1045049275, 1100919095, 1159773922, 1221753909, 1287084611, // 190-199
            1697021059 // 200
    };
    private static final int[] equip = {1, 15, 19, 23, 35, 43, 98, 188, 237, 280, 304, 331, 571, 656, 840, 1060, 1193, 1467, 1784, 1976, 2357, 2791, 3052, 3560, 4128, 4469, 5123, 5844, 6276, 7093, 10000};
    private static final int[] pet = {1, 1, 3, 6, 14, 31, 60, 108, 181, 287, 434, 632, 891, 1224, 1642, 2161, 2793, 3557, 4467, 5542, 6801, 8263, 9950, 11882, 14084, 16578, 19391, 22547, 26074, 30000, 2147483647};
    private static final int[] mount = {1, 24, 50, 105, 134, 196, 254, 263, 315, 367, 430, 543, 587, 679, 725, 897, 1146, 1394, 1701, 2247, 2543, 2898, 3156, 3313, 3584, 3923, 4150, 4305, 4550, 5600};

    public static int getExpNeededForLevel(int level) {
        return level > 200 ? 2000000000 : exp[level];
    }

    public static int getTamenessNeededForLevel(int level) {
        return pet[level];
    }

    public static int getMountExpNeededForLevel(int level) {
        return mount[level];
    }

    public static int getEquipExpNeededForLevel(int level) {
        return equip[level];
    }

    /**
     * 获取坐骑最高等级
     */
    public static int getMountMaxLevel() {
        return mount.length;
    }


}
