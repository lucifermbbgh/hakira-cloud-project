package com.hakira.ledger.entry.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 坏账计提政策 Mapper
 *
 * @author hakiraKafka
 */
@Mapper
public interface BadDebtPolicyMapper {

    @Select("SELECT bucket_name AS bucketName, min_days AS minDays, max_days AS maxDays, " +
            "rate, sort, status FROM baddebt_policy ORDER BY sort")
    List<Map<String, Object>> selectAll();

    @Insert("INSERT INTO baddebt_policy(bucket_name, min_days, max_days, rate, sort, status) " +
            "VALUES(#{bucketName}, #{minDays}, #{maxDays}, #{rate}, #{sort}, #{status}) " +
            "ON DUPLICATE KEY UPDATE min_days=VALUES(min_days), max_days=VALUES(max_days), " +
            "rate=VALUES(rate), sort=VALUES(sort), status=VALUES(status)")
    int upsert(@Param("bucketName") String bucketName,
               @Param("minDays") int minDays,
               @Param("maxDays") int maxDays,
               @Param("rate") BigDecimal rate,
               @Param("sort") int sort,
               @Param("status") int status);
}
