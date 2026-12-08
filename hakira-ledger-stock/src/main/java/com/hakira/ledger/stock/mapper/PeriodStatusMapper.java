package com.hakira.ledger.stock.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 会计期间状态查询（库存结转凭证写入前校验，防止写入已结账期间）
 *
 * @author hakiraKafka
 */
@Mapper
public interface PeriodStatusMapper {

    @Select("SELECT status FROM accounting_period WHERE period = #{period}")
    String selectStatus(@Param("period") String period);

    @Insert("INSERT IGNORE INTO accounting_period(period, status, version) VALUES(#{period}, 'OPEN', 0)")
    int insertOpen(@Param("period") String period);
}
