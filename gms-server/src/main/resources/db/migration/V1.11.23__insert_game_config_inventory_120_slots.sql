INSERT INTO `game_config`(`config_type`, `config_sub_type`, `config_clazz`, `config_code`, `config_value`, `config_desc`, `update_time`)
SELECT 'server', 'Game Mechanics', 'java.lang.Boolean', 'use_inventory_120_slots', 'false', 'use_inventory_120_slots', CURRENT_TIMESTAMP
WHERE NOT EXISTS (
    SELECT 1 FROM `game_config` WHERE `config_type` = 'server' AND `config_code` = 'use_inventory_120_slots'
);

INSERT INTO `lang_resources`(`lang_type`, `lang_base`, `lang_code`, `lang_value`, `lang_extend`)
SELECT 'zh-CN', 'game_config', 'use_inventory_120_slots', '是否启用120格背包（默认关闭，重新登录生效，需配套ijl15客户端）。普通栏上限和现金栏固定容量为96或120格。关闭期间角色重新登录时，永久删除第97至120格的物品和超出96格的已购容量。', NULL
WHERE NOT EXISTS (
    SELECT 1 FROM `lang_resources` WHERE `lang_type` = 'zh-CN' AND `lang_base` = 'game_config' AND `lang_code` = 'use_inventory_120_slots'
);

INSERT INTO `lang_resources`(`lang_type`, `lang_base`, `lang_code`, `lang_value`, `lang_extend`)
SELECT 'en-US', 'game_config', 'use_inventory_120_slots', 'Enable 120 inventory slots (off by default; log in again with matching ijl15). Standard tabs cap at 96 or 120; CASH starts full. Logging in while disabled permanently removes items in slots 97-120 and purchased capacity above 96.', NULL
WHERE NOT EXISTS (
    SELECT 1 FROM `lang_resources` WHERE `lang_type` = 'en-US' AND `lang_base` = 'game_config' AND `lang_code` = 'use_inventory_120_slots'
);
