-- 本地开发初始化账号，与 application-local.yml 及 cachecloud-web 默认配置一致
CREATE USER IF NOT EXISTS 'cpa'@'%' IDENTIFIED BY 'cpa';
GRANT ALL PRIVILEGES ON `cloud_provider_adaptor`.* TO 'cpa'@'%';

CREATE USER IF NOT EXISTS 'cachecloud-open'@'%' IDENTIFIED BY 'cachecloud-open';
GRANT ALL PRIVILEGES ON `cachecloud_open`.* TO 'cachecloud-open'@'%';

FLUSH PRIVILEGES;
