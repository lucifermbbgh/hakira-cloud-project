package com.hakira.ledger.entry.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 会计科目表 Mapper（校验分录科目合法性 + 字典查询）
 *
 * @author hakiraKafka
 */
@Mapper
public interface AccountSubjectMapper {

    @Select("SELECT COUNT(*) FROM account_subject WHERE subject_code = #{subjectCode} AND status = 'ACTIVE'")
    int countActiveByCode(@Param("subjectCode") String subjectCode);

    /** 科目字典（前端下拉） */
    @Select("SELECT subject_code, subject_name, category, balance_direction, parent_code, subject_level " +
            "FROM account_subject WHERE status = 'ACTIVE' ORDER BY subject_code")
    List<Map<String, Object>> selectAll();
}
