-- AI 域使用独立 schema，沿用 Java 数据源；应用账号需要 mall_ai 的 DML 权限。
-- 可重复执行，不修改商城业务表。
CREATE DATABASE IF NOT EXISTS mall_ai CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS mall_ai.knowledge_document (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  latest_version INT NOT NULL DEFAULT 1,
  published_version INT NULL,
  created_by INT NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS mall_ai.knowledge_version (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  document_id BIGINT NOT NULL,
  version INT NOT NULL,
  title VARCHAR(200) NOT NULL,
  source VARCHAR(500) NOT NULL,
  file_name VARCHAR(255) NOT NULL,
  file_type VARCHAR(8) NOT NULL COMMENT 'TEXT/TXT/PDF',
  object_path VARCHAR(255) NULL,
  file_size BIGINT NOT NULL,
  content_hash CHAR(64) NOT NULL,
  original_text MEDIUMTEXT NULL,
  page_count INT NULL,
  chunk_count INT NOT NULL DEFAULT 0,
  chunk_size INT NOT NULL DEFAULT 800,
  chunk_overlap INT NOT NULL DEFAULT 120,
  parse_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  index_status VARCHAR(16) NOT NULL DEFAULT 'NOT_INDEXED',
  status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
  error_message VARCHAR(1000) NULL,
  effective_at DATETIME(3) NULL,
  published_at DATETIME(3) NULL,
  created_by INT NOT NULL,
  operation_token CHAR(36) NULL,
  processing_started_at DATETIME(3) NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_document_version (document_id, version),
  KEY idx_owner_hash (created_by, content_hash),
  KEY idx_status (status, parse_status, index_status)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS mall_ai.knowledge_chunk (
  id VARCHAR(100) NOT NULL PRIMARY KEY,
  document_id BIGINT NOT NULL,
  version INT NOT NULL,
  chunk_index INT NOT NULL,
  text TEXT NOT NULL,
  page_start INT NULL,
  page_end INT NULL,
  char_start INT NULL,
  char_end INT NULL,
  UNIQUE KEY uk_chunk_position (document_id, version, chunk_index)
) ENGINE=InnoDB;
