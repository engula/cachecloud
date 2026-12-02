-- cloud-provider-adaptor 初始数据库结构 (v1.0)
-- 建议单独账号:
--   CREATE USER 'cpa'@'%' IDENTIFIED BY 'cpa';
--   GRANT ALL ON cloud_provider_adaptor.* TO 'cpa'@'%';
--   FLUSH PRIVILEGES;

CREATE DATABASE IF NOT EXISTS `cloud_provider_adaptor` DEFAULT CHARSET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE `cloud_provider_adaptor`;

CREATE TABLE IF NOT EXISTS `cloud_credential` (
  `id`                             bigint unsigned NOT NULL AUTO_INCREMENT,
  `name`                           varchar(64)   NOT NULL COMMENT '凭证名称(唯一)',
  `provider_code`                  varchar(32)   NOT NULL COMMENT '云厂商: aliyun / aws / docker / mock',
  `auth_type`                      varchar(32)   NOT NULL DEFAULT 'AK_SK' COMMENT '认证类型: AK_SK / STS_TOKEN / ASSUME_ROLE / RUNTIME_IDENTITY',
  `access_key_id`                  varchar(512)  DEFAULT NULL COMMENT 'AccessKeyId(密文); RUNTIME_IDENTITY为空',
  `access_key_secret`              varchar(1024) DEFAULT NULL COMMENT 'AccessKeySecret(密文)',
  `security_token`                 varchar(8192) DEFAULT NULL COMMENT 'STS临时令牌 SecurityToken/SessionToken(密文), 仅STS_TOKEN',
  `token_expiration`               datetime      DEFAULT NULL COMMENT 'STS_TOKEN过期时间',
  `role_arn`                       varchar(512)  DEFAULT NULL COMMENT 'ASSUME_ROLE角色ARN (arn:aws:iam::<acct>:role/<name> / acs:ram::<uid>:role/<name>)',
  `role_session_name`              varchar(64)   DEFAULT NULL COMMENT 'ASSUME_ROLE会话名, 默认 cachecloud-provider-adaptor',
  `external_id`                    varchar(256)  DEFAULT NULL COMMENT 'ASSUME_ROLE外部ID(防混淆代理), AWS跨账号必填',
  `role_session_duration_seconds`  int           DEFAULT NULL COMMENT 'ASSUME_ROLE会话时长, 默认取cpa.credential.default-role-duration-seconds',
  `session_policy_json`            varchar(2048) DEFAULT NULL COMMENT 'ASSUME_ROLE内联会话策略(JSON明文, 非密钥)',
  `base_source`                    varchar(16)   NOT NULL DEFAULT 'STORED' COMMENT 'ASSUME_ROLE的基础身份来源: STORED=本记录ak/sk, RUNTIME=适配器自身运行时身份',
  `secret_fingerprint`             varchar(64)   DEFAULT NULL COMMENT 'HMAC-SHA256(主密钥, provider|authType|discriminator): AK_SK/STS_TOKEN用ak, ASSUME_ROLE用roleArn, RUNTIME_IDENTITY用runtime; 不可逆',
  `account_alias`                  varchar(128)  DEFAULT NULL COMMENT '云账号别名/主账号ID',
  `identity_arn`                   varchar(512)  DEFAULT NULL COMMENT '最近一次verify解析到的调用者身份ARN(GetCallerIdentity)',
  `extra_json`                     varchar(2048) DEFAULT NULL COMMENT '扩展参数JSON',
  `status`                         tinyint       NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
  `last_verify_time`               datetime      DEFAULT NULL COMMENT '最近一次校验时间',
  `last_verify_ok`                 tinyint       DEFAULT NULL COMMENT '最近一次校验结果 1成功 0失败',
  `last_verify_message`            varchar(512)  DEFAULT NULL COMMENT '最近一次校验消息(已脱敏)',
  `create_time`                    datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`                    datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_name` (`name`),
  KEY `idx_fingerprint` (`secret_fingerprint`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='云凭证';

CREATE TABLE IF NOT EXISTS `cloud_audit_log` (
  `id`            bigint unsigned NOT NULL AUTO_INCREMENT,
  `client_key`    varchar(64)  NOT NULL COMMENT '调用方access-key',
  `action`        varchar(32)  NOT NULL COMMENT 'VIEW/CREATE/UPDATE/DELETE/VERIFY/RESET',
  `resource_type` varchar(32)  NOT NULL COMMENT 'CREDENTIAL/LAUNCH_SETTING',
  `resource_id`   varchar(64)  DEFAULT NULL,
  `detail`        varchar(512) DEFAULT NULL COMMENT '脱敏摘要, 如 ***abcd / arn:aws:iam::***1234:role/x',
  `client_ip`     varchar(64)  DEFAULT NULL,
  `request_id`    varchar(64)  DEFAULT NULL,
  `create_time`   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_resource` (`resource_type`, `resource_id`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='凭证与启动配置访问审计(VM等资源的操作审计由cloud_operation承担)';

CREATE TABLE IF NOT EXISTS `cloud_vpc` (
  `id`            bigint unsigned NOT NULL AUTO_INCREMENT,
  `credential_id` bigint unsigned NOT NULL,
  `provider_code` varchar(32)   NOT NULL,
  `region_id`     varchar(64)   NOT NULL,
  `vpc_id`        varchar(64)   NOT NULL COMMENT '云上VPC ID',
  `vpc_name`      varchar(128)  DEFAULT NULL,
  `cidr_block`    varchar(64)   NOT NULL,
  `is_default`    tinyint       NOT NULL DEFAULT 0,
  `status`        varchar(32)   DEFAULT NULL,
  `managed`       tinyint       NOT NULL DEFAULT 1 COMMENT '1=本服务创建(可删除) 0=仅纳管(只读)',
  `extra_json`    varchar(2048) DEFAULT NULL,
  `create_time`   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_vpc` (`provider_code`, `region_id`, `vpc_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='VPC';

CREATE TABLE IF NOT EXISTS `cloud_subnet` (
  `id`                 bigint unsigned NOT NULL AUTO_INCREMENT,
  `credential_id`      bigint unsigned NOT NULL,
  `provider_code`      varchar(32)   NOT NULL,
  `region_id`          varchar(64)   NOT NULL,
  `zone_id`            varchar(64)   NOT NULL,
  `vpc_id`             varchar(64)   NOT NULL,
  `subnet_id`          varchar(64)   NOT NULL COMMENT '云上子网ID(vSwitch / Subnet)',
  `subnet_name`        varchar(128)  DEFAULT NULL,
  `cidr_block`         varchar(64)   NOT NULL,
  `available_ip_count` int           DEFAULT NULL,
  `status`             varchar(32)   DEFAULT NULL,
  `managed`            tinyint       NOT NULL DEFAULT 1,
  `extra_json`         varchar(2048) DEFAULT NULL,
  `create_time`        datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`        datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_subnet` (`provider_code`, `region_id`, `subnet_id`),
  KEY `idx_vpc` (`vpc_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='子网';

CREATE TABLE IF NOT EXISTS `cloud_vm` (
  `id`                  bigint unsigned NOT NULL AUTO_INCREMENT,
  `credential_id`       bigint unsigned NOT NULL,
  `provider_code`       varchar(32)   NOT NULL,
  `region_id`           varchar(64)   NOT NULL,
  `zone_id`             varchar(64)   NOT NULL,
  `instance_id`         varchar(64)   DEFAULT NULL COMMENT '云上实例ID(i-bp1… / i-0…), 创建前为NULL以支持批量PENDING行, 创建后回填',
  `create_operation_id` bigint unsigned DEFAULT NULL COMMENT '创建该虚机的操作ID(支持批量CREATE_VM轮询)',
  `instance_name`       varchar(128)  DEFAULT NULL,
  `instance_type`       varchar(64)   DEFAULT NULL,
  `image_id`            varchar(128)  DEFAULT NULL,
  `vpc_id`              varchar(64)   DEFAULT NULL,
  `subnet_id`           varchar(64)   DEFAULT NULL,
  `private_ip`          varchar(64)   DEFAULT NULL,
  `public_ip`           varchar(64)   DEFAULT NULL,
  `status`              varchar(32)   NOT NULL COMMENT '归一化状态: PENDING/STARTING/RUNNING/REBOOTING/STOPPING/STOPPED/TERMINATING/TERMINATED/UNKNOWN',
  `target_status`       varchar(32)   DEFAULT NULL COMMENT '进行中操作的目标状态',
  `charge_type`         varchar(32)   DEFAULT NULL COMMENT 'PostPaid(默认)',
  `cpu`                 int           DEFAULT NULL COMMENT 'vCPU',
  `memory_gb`           int           DEFAULT NULL,
  `disk_gb`             int           DEFAULT NULL COMMENT '系统盘+数据盘',
  `os_type`             varchar(32)   DEFAULT NULL COMMENT 'centos / ubuntu / amazon-linux …',
  `placement_role`      varchar(16)   NOT NULL DEFAULT 'ANY' COMMENT '部署角色亲和标签: PRIMARY / REPLICA / SENTINEL / ANY',
  `host_pool_status`    varchar(32)   NOT NULL DEFAULT 'NOT_REGISTERED' COMMENT 'NOT_REGISTERED/REGISTERED/REMOVED(cachecloud-web回写)',
  `managed`             tinyint       NOT NULL DEFAULT 1,
  `extra_json`          varchar(4096) DEFAULT NULL,
  `create_time`         datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`         datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_instance` (`provider_code`, `region_id`, `instance_id`),
  KEY `idx_private_ip` (`private_ip`),
  KEY `idx_status` (`status`),
  KEY `idx_create_op` (`create_operation_id`),
  KEY `idx_zone_role` (`zone_id`, `placement_role`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='云主机';

CREATE TABLE IF NOT EXISTS `cloud_launch_setting` (
  `id`             bigint unsigned NOT NULL AUTO_INCREMENT,
  `credential_id`  bigint unsigned NOT NULL,
  `provider_code`  varchar(32)   NOT NULL,
  `region_id`      varchar(64)   NOT NULL,
  `role_scope`     varchar(16)   NOT NULL DEFAULT 'DEFAULT' COMMENT '作用角色: DEFAULT / DATA(主从数据节点) / SENTINEL(哨兵)',
  `instance_type`  varchar(64)   DEFAULT NULL COMMENT '默认实例规格(保存时按云上目录+VmRules校验)',
  `image_id`       varchar(128)  DEFAULT NULL COMMENT '默认镜像ID或名称',
  `zone_id`        varchar(64)   DEFAULT NULL COMMENT '默认可用区',
  `subnet_id`      varchar(64)   DEFAULT NULL COMMENT '默认子网ID',
  `zone_plan_json` varchar(2048) DEFAULT NULL COMMENT '可选默认主从可用区方案JSON(ZonePlan)',
  `system_disk_gb` int           DEFAULT NULL,
  `data_disk_gb`   int           DEFAULT NULL,
  `updated_by`     varchar(64)   DEFAULT NULL COMMENT '最后修改的调用方access-key',
  `create_time`    datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`    datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_launch_setting` (`credential_id`, `region_id`, `role_scope`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='运行期可配置的默认启动/机型参数(按凭证+区域+角色)';

CREATE TABLE IF NOT EXISTS `cloud_operation` (
  `id`                  bigint unsigned NOT NULL AUTO_INCREMENT,
  `credential_id`       bigint unsigned NOT NULL,
  `provider_code`       varchar(32)   NOT NULL,
  `region_id`           varchar(64)   NOT NULL,
  `resource_type`       varchar(32)   NOT NULL COMMENT 'VM/VPC/SUBNET',
  `resource_id`         varchar(64)   DEFAULT NULL COMMENT '云上资源ID(单资源操作回填; 批量CREATE_VM为NULL, 由cloud_vm.create_operation_id关联)',
  `action`              varchar(32)   NOT NULL COMMENT 'CREATE_VM/START_VM/STOP_VM/REBOOT_VM/DELETE_VM/CREATE_VPC/DELETE_VPC/CREATE_SUBNET/DELETE_SUBNET',
  `status`              varchar(16)   NOT NULL COMMENT 'PENDING/RUNNING/SUCCESS/FAILED',
  `target_status`       varchar(32)   DEFAULT NULL COMMENT '资源需达到的归一化状态',
  `provider_request_id` varchar(128)  DEFAULT NULL,
  `provider_task_id`    varchar(128)  DEFAULT NULL,
  `request_json`        varchar(4096) DEFAULT NULL COMMENT '发起请求的参数(不含密钥)',
  `result_json`         varchar(4096) DEFAULT NULL,
  `error_code`          varchar(64)   DEFAULT NULL,
  `error_message`       varchar(1024) DEFAULT NULL,
  `created_by`          varchar(64)   DEFAULT NULL COMMENT '调用方access-key',
  `create_time`         datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`         datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `finish_time`         datetime      DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_status` (`status`),
  KEY `idx_resource` (`resource_type`, `resource_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='异步操作记录';
