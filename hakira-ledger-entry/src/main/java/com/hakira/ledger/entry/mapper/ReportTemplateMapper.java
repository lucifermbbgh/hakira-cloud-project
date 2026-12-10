package com.hakira.ledger.entry.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 报表模板 Mapper（PHASE-10）
 *
 * @author hakiraKafka
 */
@Mapper
public interface ReportTemplateMapper {

    @Select("SELECT id, report_code AS reportCode, line_code AS lineCode, line_name AS lineName, " +
            "subject_codes AS subjectCodes, sort, status FROM report_template " +
            "WHERE report_code = #{reportCode} AND status = 1 ORDER BY sort, id")
    List<Map<String, Object>> selectActive(@Param("reportCode") String reportCode);

    @Select("SELECT id, report_code AS reportCode, line_code AS lineCode, line_name AS lineName, " +
            "subject_codes AS subjectCodes, sort, status FROM report_template " +
            "WHERE report_code = #{reportCode} ORDER BY sort, id")
    List<Map<String, Object>> selectAll(@Param("reportCode") String reportCode);

    @Delete("DELETE FROM report_template WHERE report_code = #{reportCode}")
    int deleteByReport(@Param("reportCode") String reportCode);

    @Insert("INSERT INTO report_template(report_code, line_code, line_name, subject_codes, sort, status) " +
            "VALUES(#{reportCode}, #{lineCode}, #{lineName}, #{subjectCodes}, #{sort}, #{status})")
    int insert(@Param("reportCode") String reportCode,
               @Param("lineCode") String lineCode,
               @Param("lineName") String lineName,
               @Param("subjectCodes") String subjectCodes,
               @Param("sort") int sort,
               @Param("status") int status);
}
