-- A01 PO v1. Source options are populated by PURCHASE_ORDER_SOURCE_OPTIONS.
SET @po_oid = '96548c75-a534-11f1-a8b5-005056c00001';
SET @po_old = 'd77d32104fe4f8c8f133054f4d31506407b99aab0023be2416af1a158d2a3c24';
SET @po_key = CONCAT('"type": "select",',CHAR(10),'          "key": "sourceRequestNo",');
SET @po_intermediate = '7c7b887a698b43ec6e1ef53ded719919a3e564b00ec6e0d65a94fb0cb0e80614';
SET @po_script = NULL;
SET @po_new = NULL;
START TRANSACTION;
SELECT IF(CONTENT_SHA256=@po_intermediate,SCHEMA_CONTENT,REPLACE(SCHEMA_CONTENT, @po_key, CONCAT('"type": "hidden", "key": "applicantAccount", "input": true, "label": "Applicant" },',CHAR(10),'        { ',@po_key, CHAR(10),
  '          "dataSrc": "json", "valueProperty": "value", "template": "<span>{{ item.label }}</span>",'))),
REPLACE(CUSTOM_SCRIPT_CONTENT,'await ctx.setSelectOptions(',
'ctx.getComponent("sourceRequestNo").component.data.json = (opts.sources || []).map(({label, value}) => ({label, value}));
        await ctx.setSelectOptions(')
INTO @po_new,@po_script FROM fm_form_version
WHERE OID=@po_oid AND TENANT_ID='A01' AND VERSION_NO=1 AND VERSION_STATUS='PUBLISHED'
  AND FORM_ID='96548520-a534-11f1-a8b5-005056c00001'
  AND CONTENT_SHA256 IN (@po_old,@po_intermediate)
  AND SHA2(CONCAT(SCHEMA_CONTENT,CHAR(10),UI_SCHEMA_CONTENT,CHAR(10),CUSTOM_SCRIPT_CONTENT),256)=CONTENT_SHA256
FOR UPDATE;
UPDATE fm_form_version
SET SCHEMA_CONTENT=@po_new, CUSTOM_SCRIPT_CONTENT=@po_script,
    CONTENT_SHA256=SHA2(CONCAT(@po_new,CHAR(10),UI_SCHEMA_CONTENT,CHAR(10),@po_script),256),
    UUSERID='PATCH_PO_SCHEMA', UDATE=CURRENT_TIMESTAMP(3)
WHERE OID=@po_oid AND TENANT_ID='A01' AND VERSION_NO=1 AND VERSION_STATUS='PUBLISHED'
  AND CONTENT_SHA256 IN (@po_old,@po_intermediate) AND LOCATE('component.data.json',@po_script)>0 AND JSON_VALID(@po_new)
  AND JSON_VALUE(@po_new,'$.components[0].components[1].type')='hidden'
  AND JSON_VALUE(@po_new,'$.components[0].components[2].dataSrc')='json';
SET @po_rows=ROW_COUNT();
COMMIT;
SELECT @po_rows AS updated_rows, JSON_VALUE(SCHEMA_CONTENT,'$.components[0].components[1].key') AS applicant,
 JSON_VALUE(SCHEMA_CONTENT,'$.components[0].components[2].dataSrc') AS source_type,
 CONTENT_SHA256=SHA2(CONCAT(SCHEMA_CONTENT,CHAR(10),UI_SCHEMA_CONTENT,CHAR(10),CUSTOM_SCRIPT_CONTENT),256) AS digest_ok
FROM fm_form_version WHERE OID=@po_oid;
