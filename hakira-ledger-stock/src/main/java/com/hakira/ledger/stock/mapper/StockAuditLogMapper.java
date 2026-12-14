package com.hakira.ledger.stock.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 库存侧审计日志写入（与 entry 服务共用 audit_log 表）
 *
 * @author hakiraKafka
 */
@Mapper
public interface StockAuditLogMapper {

    @Insert("INSERT INTO audit_log(operation, operator, entity_type, entity_id, detail) " +
            "VALUES(#{operation}, #{operator}, #{entityType}, #{entityId}, #{detail})")
    int insert(@Param("operation") String operation,
               @Param("operator") String operator,
               @Param("entityType") String entityType,
               @Param("entityId") String entityId,
               @Param("detail") String detail);
}
