package org.gms.dao.mapper;

import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.gms.dao.entity.InventoryitemsDO;

/**
 *  映射层。
 *
 * @author sleep
 * @since 2024-05-24
 */
public interface InventoryitemsMapper extends BaseMapper<InventoryitemsDO> {
    @Delete("""
            DELETE i, e FROM inventoryitems i LEFT JOIN inventoryequipment e USING (inventoryitemid)
            WHERE i.characterid = #{characterId} AND i.type = #{type} AND i.position > #{limit}
            """)
    void deleteOverflowItems(@Param("characterId") int characterId, @Param("type") int type, @Param("limit") int limit);
}
