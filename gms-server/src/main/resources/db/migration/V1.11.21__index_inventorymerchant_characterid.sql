-- 店主清货、领取与到期回收均按角色查找；避免扫描并锁定其他商店的库存。
SET @merchant_index_sql = IF(
    EXISTS(SELECT 1 FROM information_schema.STATISTICS
           WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inventorymerchant'
             AND SEQ_IN_INDEX = 1 AND COLUMN_NAME = 'characterid'),
    'SELECT 1',
    'ALTER TABLE `inventorymerchant` ADD INDEX `idx_inventorymerchant_characterid` (`characterid`)'
);
PREPARE merchant_index_stmt FROM @merchant_index_sql;
EXECUTE merchant_index_stmt;
DEALLOCATE PREPARE merchant_index_stmt;
