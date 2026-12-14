package com.hakira.ledger.entry.mapper;

import com.hakira.ledger.entry.pojo.JournalEntry;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.util.List;

/**
 * 会计分录头表 Mapper
 *
 * @author hakiraKafka
 */
@Mapper
public interface JournalEntryMapper {

    @Insert("INSERT INTO journal_entry(entry_id, entry_date, voucher_no, description, total_debit, total_credit, status, version) " +
            "VALUES(#{entryId}, #{entryDate}, #{voucherNo}, #{description}, #{totalDebit}, #{totalCredit}, #{status}, 0)")
    int insert(JournalEntry entry);

    @Select("SELECT * FROM journal_entry WHERE entry_id = #{entryId}")
    JournalEntry selectByEntryId(@Param("entryId") String entryId);

    @Update("UPDATE journal_entry SET status = #{status}, version = version + 1 " +
            "WHERE entry_id = #{entryId} AND version = #{version}")
    int updateStatus(@Param("entryId") String entryId,
                     @Param("status") String status,
                     @Param("version") int version);

    @Update("UPDATE journal_entry SET workflow_instance_id = #{processInstanceId} WHERE entry_id = #{entryId}")
    int updateWorkflowInstance(@Param("entryId") String entryId,
                               @Param("processInstanceId") String processInstanceId);

    @Select("SELECT MAX(voucher_no) FROM journal_entry WHERE voucher_no LIKE CONCAT('PZ-', #{dateStr}, '-%')")
    String selectMaxVoucherNo(@Param("dateStr") String dateStr);

    /**
     * 凭证号发号（原子、并发安全）：首次插入 seq=1，重复执行 seq+1，并通过 LAST_INSERT_ID 回传
     */
    @Insert("INSERT INTO voucher_sequence(seq_date, seq) VALUES(#{dateStr}, LAST_INSERT_ID(1)) " +
            "ON DUPLICATE KEY UPDATE seq = LAST_INSERT_ID(seq + 1)")
    int nextVoucherSeq(@Param("dateStr") String dateStr);

    /** 取当前会话上一次 LAST_INSERT_ID（与 nextVoucherSeq 同一事务/连接内调用） */
    @Select("SELECT LAST_INSERT_ID()")
    int lastInsertId();

    /** 期间内系统结转凭证（用于反结账清理） */
    @Select("SELECT * FROM journal_entry WHERE description LIKE '结转%' " +
            "AND entry_date >= #{startDate} AND entry_date < #{endDate} ORDER BY entry_id")
    List<JournalEntry> selectTransferEntries(@Param("startDate") LocalDate startDate,
                                              @Param("endDate") LocalDate endDate);

    @Delete("DELETE FROM journal_entry WHERE entry_id = #{entryId}")
    int deleteById(@Param("entryId") String entryId);

    @Select("<script>" +
            "SELECT * FROM journal_entry e WHERE 1=1" +
            "<if test='fromDate != null and fromDate != \"\"'> AND e.entry_date &gt;= #{fromDate}</if>" +
            "<if test='toDate != null and toDate != \"\"'> AND e.entry_date &lt;= #{toDate}</if>" +
            "<if test='status != null and status != \"\"'> AND e.status = #{status}</if>" +
            "<if test='accountCode != null and accountCode != \"\"'> AND EXISTS (SELECT 1 FROM journal_entry_line l WHERE l.entry_id = e.entry_id AND l.entry_date = e.entry_date AND l.subject_code = #{accountCode})</if>" +
            " ORDER BY e.entry_date DESC, e.entry_id DESC LIMIT #{offset}, #{size}" +
            "</script>")
    List<JournalEntry> searchPage(@Param("fromDate") String fromDate,
                                  @Param("toDate") String toDate,
                                  @Param("accountCode") String accountCode,
                                  @Param("status") String status,
                                  @Param("offset") int offset,
                                  @Param("size") int size);

    @Select("<script>" +
            "SELECT COUNT(*) FROM journal_entry e WHERE 1=1" +
            "<if test='fromDate != null and fromDate != \"\"'> AND e.entry_date &gt;= #{fromDate}</if>" +
            "<if test='toDate != null and toDate != \"\"'> AND e.entry_date &lt;= #{toDate}</if>" +
            "<if test='status != null and status != \"\"'> AND e.status = #{status}</if>" +
            "<if test='accountCode != null and accountCode != \"\"'> AND EXISTS (SELECT 1 FROM journal_entry_line l WHERE l.entry_id = e.entry_id AND l.entry_date = e.entry_date AND l.subject_code = #{accountCode})</if>" +
            "</script>")
    long countSearch(@Param("fromDate") String fromDate,
                     @Param("toDate") String toDate,
                     @Param("accountCode") String accountCode,
                     @Param("status") String status);
}
