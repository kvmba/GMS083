-- 黑暗之室：三种幼独角狮均按 GMS095 的基础概率独立掉落每页，不要求已接取任务 3099。
INSERT INTO `drop_data` (`dropperid`, `itemid`, `minimum_quantity`, `maximum_quantity`, `questid`, `chance`)
SELECT mobs.mob_id, pages.page_id, 1, 1, 0, pages.rate
FROM (SELECT 9300051 AS mob_id UNION ALL SELECT 9300052 UNION ALL SELECT 9300053) AS mobs
JOIN (
    SELECT 4001064 AS page_id, 20000 AS rate
    UNION ALL SELECT 4001065, 20000
    UNION ALL SELECT 4001066,  5000
    UNION ALL SELECT 4001067, 20000
    UNION ALL SELECT 4001068, 20000
    UNION ALL SELECT 4001069, 20000
    UNION ALL SELECT 4001070, 20000
    UNION ALL SELECT 4001071, 20000
    UNION ALL SELECT 4001072,  1000
    UNION ALL SELECT 4001073, 20000
) AS pages ON TRUE
ON DUPLICATE KEY UPDATE
    `minimum_quantity` = 1, `maximum_quantity` = 1, `questid` = 0, `chance` = VALUES(`chance`);

-- 监狱宝箱按掉率倍率除以 chance 判定，完整日记本的基础掉率为 1%。
UPDATE `reactordrops`
SET `chance` = 100
WHERE `reactorid` = 2002018 AND `itemid` = 4161014 AND `questid` = 3099;
