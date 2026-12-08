package com.hakira.ledger.entry.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 辅助核算维度/维度值校验 Mapper（Phase 7）
 *
 * @author hakiraKafka
 */
@Mapper
public interface AuxiliaryMapper {

    @Select("SELECT COUNT(*) FROM auxiliary_dimension WHERE dimension_code = #{dimensionCode} AND status = 'ACTIVE'")
    int countActiveDimension(@Param("dimensionCode") String dimensionCode);

    @Select("SELECT COUNT(*) FROM auxiliary_value WHERE dimension_code = #{dimensionCode} AND value_code = #{valueCode} AND status = 'ACTIVE'")
    int countActiveValue(@Param("dimensionCode") String dimensionCode, @Param("valueCode") String valueCode);

    /** 辅助核算维度字典 */
    @Select("SELECT dimension_code, dimension_name FROM auxiliary_dimension WHERE status = 'ACTIVE' ORDER BY dimension_code")
    List<Map<String, Object>> selectDimensions();

    /** 辅助核算维度值字典 */
    @Select("SELECT dimension_code, value_code, value_name FROM auxiliary_value WHERE status = 'ACTIVE' " +
            "ORDER BY dimension_code, value_code")
    List<Map<String, Object>> selectValues();
}
