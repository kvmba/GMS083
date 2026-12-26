INSERT INTO `game_config`(`config_type`, `config_sub_type`, `config_clazz`, `config_code`, `config_value`, `config_desc`, `update_time`)
SELECT 'server', 'Game Mechanics', 'java.lang.Boolean', 'use_equipment_level_up_speed_jump', 'true', 'use_equipment_level_up_speed_jump', CURRENT_TIMESTAMP
WHERE NOT EXISTS (
    SELECT 1 FROM `game_config`
    WHERE `config_type` = 'server' AND `config_code` = 'use_equipment_level_up_speed_jump'
);

INSERT INTO `lang_resources`(`lang_type`, `lang_base`, `lang_code`, `lang_value`, `lang_extend`)
SELECT 'zh-CN', 'game_config', 'use_equipment_level_up_speed_jump', '装备升级时是否随机增加移动速度和跳跃力（默认开启）', NULL
WHERE NOT EXISTS (
    SELECT 1 FROM `lang_resources`
    WHERE `lang_type` = 'zh-CN' AND `lang_base` = 'game_config' AND `lang_code` = 'use_equipment_level_up_speed_jump'
);

INSERT INTO `lang_resources`(`lang_type`, `lang_base`, `lang_code`, `lang_value`, `lang_extend`)
SELECT 'en-US', 'game_config', 'use_equipment_level_up_speed_jump', 'Allow equipment to gain random movement speed and jump bonuses on level up (enabled by default).', NULL
WHERE NOT EXISTS (
    SELECT 1 FROM `lang_resources`
    WHERE `lang_type` = 'en-US' AND `lang_base` = 'game_config' AND `lang_code` = 'use_equipment_level_up_speed_jump'
);
