-- Requires FmTaskActionHookExecutor boolean: support. Apply after ga-source-attachments.
SET @ga_oid='75870243-a542-11f1-a8b5-005056c00001';
SET @ga_old='4a0744024f5547b5317925f93de8068ff0be4119bfaec73fd2747648d25333e2';
SET @ga_ui=NULL;
START TRANSACTION;
SELECT REPLACE(REPLACE(REPLACE(UI_SCHEMA_CONTENT,
 '"validation.requires','"boolean:validation.requires'),
 '"validation.hasPaymentRisk"', '"boolean:validation.hasPaymentRisk"'),
 '"validation.shortCloseRequested"', '"boolean:validation.shortCloseRequested"')
INTO @ga_ui FROM fm_form_version
WHERE TENANT_ID='A01' AND OID=@ga_oid AND VERSION_NO=1 AND VERSION_STATUS='PUBLISHED'
 AND CONTENT_SHA256=@ga_old
 AND SHA2(CONCAT(SCHEMA_CONTENT,CHAR(10),UI_SCHEMA_CONTENT,CHAR(10),CUSTOM_SCRIPT_CONTENT),256)=@ga_old
FOR UPDATE;
UPDATE fm_form_version SET UI_SCHEMA_CONTENT=@ga_ui,
 CONTENT_SHA256=SHA2(CONCAT(SCHEMA_CONTENT,CHAR(10),@ga_ui,CHAR(10),CUSTOM_SCRIPT_CONTENT),256),
 UUSERID='PATCH_GA_HOOK',UDATE=CURRENT_TIMESTAMP(3)
WHERE TENANT_ID='A01' AND OID=@ga_oid AND CONTENT_SHA256=@ga_old
 AND JSON_VALID(@ga_ui) AND LENGTH(@ga_ui)-LENGTH(REPLACE(@ga_ui,'boolean:',''))=80;
SELECT ROW_COUNT() AS updated_rows;
COMMIT;
SELECT CONTENT_SHA256=SHA2(CONCAT(SCHEMA_CONTENT,CHAR(10),UI_SCHEMA_CONTENT,CHAR(10),CUSTOM_SCRIPT_CONTENT),256) AS digest_ok,
 (LENGTH(UI_SCHEMA_CONTENT)-LENGTH(REPLACE(UI_SCHEMA_CONTENT,'boolean:','')))/8 AS converted_fields
FROM fm_form_version WHERE TENANT_ID='A01' AND OID=@ga_oid;
