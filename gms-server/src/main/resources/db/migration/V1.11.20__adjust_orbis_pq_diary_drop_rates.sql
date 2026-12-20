-- 监狱宝箱：整本女神的日记本基础掉率为 1/5（20%）。
UPDATE `reactordrops`
SET `chance` = 5
WHERE `reactorid` = 2002018 AND `itemid` = 4161014 AND `questid` = 3099;

-- 黑暗之室：三种幼独角狮掉落的十页日记，每页基础掉率统一为 2%。
UPDATE `drop_data`
SET `chance` = 20000
WHERE `dropperid` IN (9300051, 9300052, 9300053)
  AND `itemid` BETWEEN 4001064 AND 4001073 AND `questid` = 0;
