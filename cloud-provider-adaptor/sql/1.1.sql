-- cloud-provider-adaptor 1.0 -> 1.1 增量变更（Milestone M7：支持 GCP Service Account JSON 与规范实例 ID <zone>/<name>）
-- 说明：遵循不修改已发布 1.0.sql 约定，生产升级时依次执行 1.0.sql（新建库）与 1.1.sql（存量库增量变更）。
-- 变更语句带库名限定，可在任意默认库上下文（如 docker initdb 的 cachecloud_open）执行。

ALTER TABLE `cloud_provider_adaptor`.`cloud_credential`
    MODIFY COLUMN `access_key_secret` TEXT NULL COMMENT '加密后的 AccessKeySecret（GCP 为完整 Service Account JSON，AES-256-GCM 加密后约 3.2KB）';

ALTER TABLE `cloud_provider_adaptor`.`cloud_vm`
    MODIFY COLUMN `instance_id` VARCHAR(128) NULL COMMENT '云端实例 ID（GCP 规范格式为 <zone>/<instanceName>，最长 90 字符）';

ALTER TABLE `cloud_provider_adaptor`.`cloud_operation`
    MODIFY COLUMN `resource_id` VARCHAR(128) NULL COMMENT '关联资源 ID（兼容 GCP 规范实例 ID）';
