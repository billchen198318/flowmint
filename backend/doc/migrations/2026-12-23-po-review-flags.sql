-- A01 purchase order. Convert only recognized 0/1 results from the validation query.
SET @old_digest='85264ae9c7bfd1cbea71ff70cfedd7e8d2ccd3d4160f0ff877563d03d59770ff';
SET @old_js='if (Object.prototype.hasOwnProperty.call(v, key)) ctx.data[key] = v[key];';
SET @new_js='if (![true, false, 1, 0, "1", "0"].includes(v[key])) throw new Error("Invalid review flag: " + key);
      ctx.data[key] = [true, 1, "1"].includes(v[key]);';
START TRANSACTION;
UPDATE fm_form_version
SET CONTENT_SHA256=SHA2(CONCAT(SCHEMA_CONTENT,CHAR(10),UI_SCHEMA_CONTENT,CHAR(10),
    REPLACE(CUSTOM_SCRIPT_CONTENT,@old_js,@new_js)),256),
    CUSTOM_SCRIPT_CONTENT=REPLACE(CUSTOM_SCRIPT_CONTENT,@old_js,@new_js),
    UUSERID='PATCH_PO_FLAGS', UDATE=CURRENT_TIMESTAMP(3)
WHERE TENANT_ID='A01' AND OID='96548c75-a534-11f1-a8b5-005056c00001'
  AND VERSION_NO=1 AND VERSION_STATUS='PUBLISHED' AND CONTENT_SHA256=@old_digest
  AND SHA2(CONCAT(SCHEMA_CONTENT,CHAR(10),UI_SCHEMA_CONTENT,CHAR(10),CUSTOM_SCRIPT_CONTENT),256)=@old_digest
  AND LOCATE(@old_js,CUSTOM_SCRIPT_CONTENT)>0;
SELECT ROW_COUNT() AS forms_patched;
-- One-off type repair for PO-A01-202612-000001. Original submit snapshot is retained.

UPDATE fm_form_data
SET DATA_CONTENT=JSON_SET(DATA_CONTENT,
    '$.requiresLegalReview',false,'$.requiresTechnicalReview',false,
    '$.requiresSupplierReview',true,'$.requiresFinanceReview',false,'$.requiresHigherApproval',false),
    LOCK_VERSION=LOCK_VERSION+1, UUSERID='PATCH_PO_FLAGS', UDATE=CURRENT_TIMESTAMP(3)
WHERE TENANT_ID='A01' AND BUSINESS_KEY='9d917a76-8d85-428d-a3b2-c784aab195b0'
  AND OID='ba9cdb0a-fe70-11f1-930a-7146412a67cc'
  AND DATA_STATUS='SUBMITTED' AND REVISION_NO=1 AND LOCK_VERSION=0
  AND SHA2(DATA_CONTENT,256)='d1b0449cea7dd20b666bb96366919e0c6d5d1219ab86bab2a8be3a91a2eeeea1'
  AND EXISTS (SELECT 1 FROM act_ru_task WHERE ID_='badd668b-fe70-11f1-930a-902e16ae3e2d' AND TASK_DEF_KEY_='purchasePreparation');
SELECT ROW_COUNT() AS orders_patched;
COMMIT;
