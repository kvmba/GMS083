package org.gms.dao.mapper;

import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.gms.dao.entity.CharactersDO;

import java.util.List;

/**
 *  映射层。
 *
 * @author sleep
 * @since 2024-05-24
 */
public interface CharactersMapper extends BaseMapper<CharactersDO> {
    @Update("UPDATE characters SET HasMerchant = #{value}")
    void updateAllHasMerchant(Integer value);

    @Update("""
            UPDATE characters SET equipslots = LEAST(equipslots, #{limit}), useslots = LEAST(useslots, #{limit}),
                                  setupslots = LEAST(setupslots, #{limit}), etcslots = LEAST(etcslots, #{limit})
            WHERE id = #{characterId}
            """)
    void capInventorySlots(@Param("characterId") int characterId, @Param("limit") int limit);

    @Select("SELECT id, world FROM characters WHERE accountid = #{accountId}")
    List<CharactersDO> selectIdAndWorldListByAccountId(int accountId);
}
