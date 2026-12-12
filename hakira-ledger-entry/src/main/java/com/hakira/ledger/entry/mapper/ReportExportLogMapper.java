package com.hakira.ledger.entry.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

@Mapper
public interface ReportExportLogMapper {

    @Insert("INSERT INTO report_export_log(report_type, period, template_id, format, operator, ip, status, error_msg) " +
            "VALUES(#{reportType}, #{period}, #{templateId}, #{format}, #{operator}, #{ip}, #{status}, #{errorMsg})")
    int insert(@Param("reportType") String reportType,
               @Param("period") String period,
               @Param("templateId") String templateId,
               @Param("format") String format,
               @Param("operator") String operator,
               @Param("ip") String ip,
               @Param("status") String status,
               @Param("errorMsg") String errorMsg);

    @Select("SELECT id, report_type AS reportType, period, template_id AS templateId, format, " +
            "operator, ip, status, error_msg AS errorMsg, created_at AS createdAt " +
            "FROM report_export_log ORDER BY id DESC LIMIT #{offset}, #{size}")
    List<Map<String, Object>> page(@Param("offset") int offset, @Param("size") int size);

    @Select("SELECT COUNT(*) FROM report_export_log")
    long count();
}
