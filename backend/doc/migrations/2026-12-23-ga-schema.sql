-- A01 goods acceptance V1. Keep the dynamic PO list available on Form.io refresh.
SET @ga_oid='75870243-a542-11f1-a8b5-005056c00001';
SET @ga_old='ce6f47c4582a25e3d330931a1d1a128f97ca930b0c390c2e415bbd4a587a3e60';
SET @ga_schema=NULL, @ga_js=NULL;
START TRANSACTION;
SELECT JSON_ARRAY_APPEND(JSON_SET(SCHEMA_CONTENT,
 '$.components[0].components[1].dataSrc','json',
 '$.components[0].components[1].valueProperty','value'),
 '$.components[0].components',JSON_OBJECT('type','hidden','key','applicantAccount','input',true,'label','申請人帳號'),
 '$.components[0].components',JSON_OBJECT('type','hidden','key','purchaseOrderDocumentNumber','input',true,'label','來源採購單號'),
 '$.components[2].components[0].components',JSON_OBJECT('type','hidden','key','assetCandidate','input',true,'label','資產候選')),
 REPLACE(REPLACE(CUSTOM_SCRIPT_CONTENT,'await ctx.setSelectOptions(',
 'ctx.getComponent("purchaseOrderNo").component.data.json = (o.orders || []).map(({label, value}) => ({label, value}));
      await ctx.setSelectOptions('),
 'if (Object.prototype.hasOwnProperty.call(v, key)) ctx.data[key] = v[key];',
 'if (!Object.prototype.hasOwnProperty.call(v, key)) continue;
      if (key === "acceptanceItemsJson") {
        ctx.data[key] = v[key];
        continue;
      }
      if (![true, false, 1, 0, "1", "0"].includes(v[key])) throw new Error("Invalid acceptance flag: " + key);
      ctx.data[key] = [true, 1, "1"].includes(v[key]);')
INTO @ga_schema,@ga_js FROM fm_form_version
WHERE TENANT_ID='A01' AND OID=@ga_oid AND VERSION_NO=1 AND VERSION_STATUS='PUBLISHED'
 AND CONTENT_SHA256=@ga_old
 AND SHA2(CONCAT(SCHEMA_CONTENT,CHAR(10),UI_SCHEMA_CONTENT,CHAR(10),CUSTOM_SCRIPT_CONTENT),256)=@ga_old
FOR UPDATE;
UPDATE fm_form_version SET SCHEMA_CONTENT=@ga_schema,CUSTOM_SCRIPT_CONTENT=@ga_js,
 CONTENT_SHA256=SHA2(CONCAT(@ga_schema,CHAR(10),UI_SCHEMA_CONTENT,CHAR(10),@ga_js),256),
 UUSERID='PATCH_GA_SCHEMA',UDATE=CURRENT_TIMESTAMP(3)
WHERE TENANT_ID='A01' AND OID=@ga_oid AND CONTENT_SHA256=@ga_old
 AND JSON_VALID(@ga_schema) AND LOCATE('component.data.json',@ga_js)>0
 AND LOCATE('Invalid acceptance flag',@ga_js)>0;
SELECT ROW_COUNT() AS patched;
COMMIT;
SELECT JSON_SEARCH(SCHEMA_CONTENT,'one','assetCandidate') AS asset_path,
 JSON_VALUE(SCHEMA_CONTENT,'$.components[0].components[1].dataSrc') AS source_type,
 CONTENT_SHA256=SHA2(CONCAT(SCHEMA_CONTENT,CHAR(10),UI_SCHEMA_CONTENT,CHAR(10),CUSTOM_SCRIPT_CONTENT),256) AS digest_ok
FROM fm_form_version WHERE OID=@ga_oid;
