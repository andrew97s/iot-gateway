-- 插件元数据改存 za_sys_platform，不再使用 plugins 目录和插件包安装。
-- 运行是否正常只存在进程内存，数据库不保留 running。
-- 应用启动时会自动补列、回填并删除 running；下面语句供手工执行。
-- MySQL 8.0+ 与 SQLite 3.35+ 均可执行。SQLite 不支持列注释。

ALTER TABLE za_sys_platform ADD COLUMN version varchar(200) NULL COMMENT '协议版本';
ALTER TABLE za_sys_platform ADD COLUMN vendor varchar(200) NULL COMMENT '对接厂商';
ALTER TABLE za_sys_platform ADD COLUMN protocol varchar(200) NULL COMMENT '对接协议（HTTP、TCP、UDP、MQTT、MQ、MODBUS等）';
ALTER TABLE za_sys_platform ADD COLUMN capabilities varchar(200) NULL COMMENT '插件能力';
ALTER TABLE za_sys_platform ADD COLUMN config_schema text NULL COMMENT '配置参数schema';
ALTER TABLE za_sys_platform DROP COLUMN running;

-- 旧版 SQLite 不支持 DROP COLUMN 时，需要重建 za_sys_platform 并复制除 running 外的字段。
-- capabilities 用逗号分隔，例如 alarm,monitor,device,control。
-- config_schema 保存原 config-schema.json 的 JSON 数组。

SELECT 1;
