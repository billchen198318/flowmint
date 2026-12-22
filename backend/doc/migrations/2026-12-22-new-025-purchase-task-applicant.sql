-- NEW-025 | MariaDB | Run after importing flowmint.sql into the selected database.
-- Preserve the submitted applicant and assignment during task initialization.
-- Expected: updated_rows = 1 (0 on replay), patch_status = OK.
-- No result or CHECK_VERSION means the published form needs manual review.
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;
SET @pr025_original = '6eb66a9f1b5dc89674da1b38042f7c2a04c3b1a3543540544296908894a70be4';
SET @pr025_account = 'if (currentApplicantAccount !== selectedApplicantAccount) {';
SET @pr025_assignment = 'if (currentAssignmentId !== selectedAssignmentId) {';
SET @pr025_guard = 'if (ctx.mode !== ''RUNTIME_TASK'' && ';
SET @pr025_new_account = CONCAT(@pr025_guard, SUBSTRING(@pr025_account, 5));
SET @pr025_new_assignment = CONCAT(@pr025_guard, SUBSTRING(@pr025_assignment, 5));

START TRANSACTION;
SET @pr025_oid = NULL, @pr025_script = NULL;
SELECT v.OID, v.CUSTOM_SCRIPT_CONTENT INTO @pr025_oid, @pr025_script
FROM fm_form_version v
JOIN fm_form_def d ON d.TENANT_ID = v.TENANT_ID AND d.FORM_ID = v.FORM_ID
WHERE v.TENANT_ID = 'A01' AND d.FORM_CODE = 'FM_PURCHASE_REQUEST'
  AND v.VERSION_NO = 1 AND v.VERSION_STATUS = 'PUBLISHED'
FOR UPDATE;

SET @pr025_patched = REPLACE(REPLACE(@pr025_script,
    @pr025_account, @pr025_new_account), @pr025_assignment, @pr025_new_assignment);

-- FmFormDefLogicServiceImpl.JsonContent.combined() uses LF between the three parts.
UPDATE fm_form_version
SET CUSTOM_SCRIPT_CONTENT = @pr025_patched,
    CONTENT_SHA256 = SHA2(CONCAT(SCHEMA_CONTENT, CHAR(10), UI_SCHEMA_CONTENT,
                                 CHAR(10), @pr025_patched), 256),
    UUSERID = 'PATCH_NEW_025', UDATE = CURRENT_TIMESTAMP(3)
WHERE OID = @pr025_oid AND TENANT_ID = 'A01' AND VERSION_NO = 1
  AND CONTENT_SHA256 = @pr025_original
  AND SHA2(CONCAT(SCHEMA_CONTENT, CHAR(10), UI_SCHEMA_CONTENT,
                  CHAR(10), @pr025_script), 256) = @pr025_original
  AND LOCATE(@pr025_account, @pr025_script) > 0
  AND LOCATE(@pr025_assignment, @pr025_script) > 0;
SET @pr025_rows = ROW_COUNT();
COMMIT;

SELECT @pr025_rows AS updated_rows, TENANT_ID, VERSION_NO, CONTENT_SHA256,
       CASE WHEN LOCATE(@pr025_new_account, CUSTOM_SCRIPT_CONTENT) > 0
             AND LOCATE(@pr025_new_assignment, CUSTOM_SCRIPT_CONTENT) > 0
             AND CONTENT_SHA256 = SHA2(CONCAT(SCHEMA_CONTENT, CHAR(10), UI_SCHEMA_CONTENT,
                                               CHAR(10), CUSTOM_SCRIPT_CONTENT), 256)
            THEN 'OK' ELSE 'CHECK_VERSION' END AS patch_status
FROM fm_form_version WHERE OID = @pr025_oid;
