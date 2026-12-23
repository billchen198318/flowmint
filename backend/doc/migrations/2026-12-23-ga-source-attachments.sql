-- Source files belong to the PO. Display references without rebinding PO file IDs.
SET @ga_old='52c2dc95edc0f792fcc1682a20844f93bf03d36ccabdda387f65173d52ee8a76';
SET @ga_oid='75870243-a542-11f1-a8b5-005056c00001';
SET @ga_s=NULL,@ga_j=NULL;
START TRANSACTION;
SELECT JSON_SET(SCHEMA_CONTENT,
 '$.components[5].components[9]',JSON_OBJECT('type','textfield','key','sourceQuotationAttachments','input',true,'disabled',true,'label','來源報價／比價附件（請至採購單查閱）'),
 '$.components[5].components[10]',JSON_OBJECT('type','textfield','key','sourceContractAttachments','input',true,'disabled',true,'label','來源合約附件（請至採購單查閱）'),
 '$.components[5].components[11]',JSON_OBJECT('type','textfield','key','sourcePurchaseAttachments','input',true,'disabled',true,'label','來源採購佐證附件（請至採購單查閱）')),
 REPLACE(CUSTOM_SCRIPT_CONTENT,'if (!Array.isArray(s[k])) s[k] = [];',
 's[k] = Array.isArray(s[k]) && s[k].length ? s.purchaseOrderDocumentNumber + " / " + s[k].length + " 件" : "";')
INTO @ga_s,@ga_j FROM fm_form_version WHERE OID=@ga_oid AND TENANT_ID='A01'
 AND VERSION_NO=1 AND VERSION_STATUS='PUBLISHED' AND CONTENT_SHA256=@ga_old
 AND SHA2(CONCAT(SCHEMA_CONTENT,CHAR(10),UI_SCHEMA_CONTENT,CHAR(10),CUSTOM_SCRIPT_CONTENT),256)=@ga_old
FOR UPDATE;
UPDATE fm_form_version SET SCHEMA_CONTENT=@ga_s,CUSTOM_SCRIPT_CONTENT=@ga_j,
 CONTENT_SHA256=SHA2(CONCAT(@ga_s,CHAR(10),UI_SCHEMA_CONTENT,CHAR(10),@ga_j),256),
 UUSERID='PATCH_GA_SOURCE',UDATE=CURRENT_TIMESTAMP(3)
WHERE OID=@ga_oid AND TENANT_ID='A01' AND CONTENT_SHA256=@ga_old
 AND JSON_VALID(@ga_s) AND LOCATE('s.purchaseOrderDocumentNumber +',@ga_j)>0;
SELECT ROW_COUNT() AS patched;
COMMIT;
