package com.hakira.ledger.quant.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

@Mapper
public interface QuantIndustryMapper {
    @Select("SELECT standard_code AS standardCode, industry_code AS industryCode, industry_name AS industryName, " +
            "level, parent_code AS parentCode FROM quant_industry_node WHERE standard_code = #{standardCode} " +
            "ORDER BY level, industry_code")
    List<Map<String, Object>> listNodes(@Param("standardCode") String standardCode);

    // PHASE3-17：SW21-SEMI 以 2026-12-30 快照加入，而医药/银行仍为 2026-12-23；
    // 必须按 industry_code 各自取最新，否则全局 MAX(as_of_date) 会让旧医药池隐身前消失。
    @Select("SELECT m.code AS code, i.name AS name, m.industry_code AS industryCode " +
            "FROM quant_industry_member m LEFT JOIN market_instrument i ON i.code = m.code " +
            "WHERE m.standard_code = #{standardCode} AND m.as_of_date = " +
            "(SELECT MAX(x.as_of_date) FROM quant_industry_member x WHERE x.standard_code = m.standard_code " +
            "AND x.industry_code = m.industry_code) " +
            "ORDER BY m.code")
    List<Map<String, Object>> listMembers(@Param("standardCode") String standardCode);
}
