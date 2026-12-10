-- 一期 Flowable：凭证关联流程实例
ALTER TABLE journal_entry
  ADD COLUMN workflow_instance_id varchar(64) NULL COMMENT 'Flowable 流程实例 ID' AFTER status;
