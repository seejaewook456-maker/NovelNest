-- 신규 가입자 혜택(확대된 AI 하루 이용권) 기간 관리를 위한 users 컬럼 추가
--
-- 실제 가입 일시(created_at)와 독립적으로 혜택 시작/종료를 저장한다. 값은 KST(Asia/Seoul) 기준 시각이며,
-- 종료 시각은 혜택에 포함되지 않는다(시작 <= 현재 < 종료).
--
-- NULL 허용인 이유: 컬럼 추가만으로 기존 행이 깨지지 않고, 이전 버전 애플리케이션으로 되돌려도
-- INSERT가 실패하지 않게 하기 위함이다. NULL인 계정은 기본 이용권이 적용된다.
--
-- 기존 회원의 값은 V12(Java 마이그레이션, org.example.global.migration)에서 채운다.
-- V1~V10과 동일하게 information_schema로 존재 여부를 확인한 뒤 없을 때만 실행한다(재실행해도 안전).

SET @stmt = (
    SELECT IF(
        (SELECT COUNT(*) FROM information_schema.COLUMNS
         WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'users' AND COLUMN_NAME = 'welcome_benefit_started_at') = 0,
        'ALTER TABLE users ADD COLUMN welcome_benefit_started_at DATETIME(6) NULL',
        'SELECT 1'
    )
);
PREPARE stmt FROM @stmt;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @stmt = (
    SELECT IF(
        (SELECT COUNT(*) FROM information_schema.COLUMNS
         WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'users' AND COLUMN_NAME = 'welcome_benefit_expires_at') = 0,
        'ALTER TABLE users ADD COLUMN welcome_benefit_expires_at DATETIME(6) NULL',
        'SELECT 1'
    )
);
PREPARE stmt FROM @stmt;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
