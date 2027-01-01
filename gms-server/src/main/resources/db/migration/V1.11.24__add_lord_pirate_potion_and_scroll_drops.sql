-- 生气、愤怒的老海盗沿用普通老海盗的药水掉率，每种卷轴的基础掉率从 0.3% 分别提升至 0.6%、0.9%。
INSERT INTO `drop_data` (`dropperid`, `itemid`, `minimum_quantity`, `maximum_quantity`, `questid`, `chance`)
SELECT boss.mob_id, d.itemid, d.minimum_quantity, d.maximum_quantity, d.questid,
       CASE WHEN d.itemid BETWEEN 2040000 AND 2049999 THEN boss.scroll_chance ELSE d.chance END
FROM `drop_data` AS d
CROSS JOIN (
    SELECT 9300105 AS mob_id, 6000 AS scroll_chance
    UNION ALL SELECT 9300106, 9000
) AS boss
WHERE d.dropperid = 9300119
  AND d.itemid IN (
      2000002, 2000004, 2000006, 2020013, 2020014, 2020015,
      2040001, 2040002, 2040401, 2040502, 2040505, 2040601,
      2040801, 2041010, 2043101, 2043201, 2044101, 2044201
  )
ON DUPLICATE KEY UPDATE
    `minimum_quantity` = VALUES(`minimum_quantity`), `maximum_quantity` = VALUES(`maximum_quantity`),
    `questid` = VALUES(`questid`), `chance` = VALUES(`chance`);
