-- NEW-022 | A01 purchase request v1 | Apply after NEW-025. Only new requests track automatic project totals.
-- Expect one update on first use, zero on replay and patch_status OK.
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;
SET @old22 = '4f345d173e58d7ff392c73b8da44b96ae31932e552ba2ca36f5f3f93ff156bc4';
SET @new22 = 'a75040adec3b694cdf59d6e885c2b4e21292f73f0152185f49aeaafb5d705128';
START TRANSACTION;
SET @oid22 = NULL, @script22 = NULL;
SELECT v.OID, v.CUSTOM_SCRIPT_CONTENT INTO @oid22, @script22
FROM fm_form_version v
JOIN fm_form_def d ON d.TENANT_ID = v.TENANT_ID AND d.FORM_ID = v.FORM_ID
WHERE v.TENANT_ID = 'A01' AND d.FORM_CODE = 'FM_PURCHASE_REQUEST'
  AND v.VERSION_NO = 1 AND v.VERSION_STATUS = 'PUBLISHED'
FOR UPDATE;

SET @script22 = REPLACE(@script22, 'const recalculate = (data) => {',
    CONCAT('// State belongs to this form instance, never to the submitted data.', CHAR(10),
    'let automaticProjectTotal;', CHAR(10),
    'let manualProjectTotal = false;', CHAR(10),
    'const recalculate = (ctx, changedKey) => {', CHAR(10),
    '  const data = ctx.data;'));
SET @script22 = REPLACE(@script22, '  if (!(Number(data.projectTotalAmount) > 0)) {',
    CONCAT('  if (ctx.mode === "RUNTIME_START") {', CHAR(10),
    '    const amount = Number(data.projectTotalAmount);', CHAR(10),
    '    if (!(amount > 0)) {', CHAR(10),
    '      manualProjectTotal = false;', CHAR(10),
    '    } else if (amount !== automaticProjectTotal || changedKey === "projectTotalAmount") {', CHAR(10),
    '      manualProjectTotal = true;', CHAR(10),
    '    }', CHAR(10),
    '    if (!manualProjectTotal) {', CHAR(10),
    '      automaticProjectTotal = data.totalAmountTwd;', CHAR(10),
    '      data.projectTotalAmount = automaticProjectTotal;', CHAR(10),
    '    }', CHAR(10),
    '  } else if (!(Number(data.projectTotalAmount) > 0)) {'));
SET @script22 = REPLACE(@script22, CONCAT('    recalculate(ctx.data);', CHAR(10),
    '    if (["items"'),
    CONCAT('    recalculate(ctx, changedKey);', CHAR(10),
    '    if (["items"'));
SET @script22 = REPLACE(@script22, '    recalculate(ctx.data);',
    '    recalculate(ctx);');

UPDATE fm_form_version
SET CUSTOM_SCRIPT_CONTENT = @script22,
    CONTENT_SHA256 = SHA2(CONCAT(SCHEMA_CONTENT, CHAR(10), UI_SCHEMA_CONTENT, CHAR(10), @script22), 256),
    UUSERID = 'PATCH_NEW_022', UDATE = CURRENT_TIMESTAMP(3)
WHERE OID = @oid22 AND TENANT_ID = 'A01' AND VERSION_NO = 1 AND VERSION_STATUS = 'PUBLISHED'
  AND SHA2(CUSTOM_SCRIPT_CONTENT, 256) = @old22 AND SHA2(@script22, 256) = @new22
  AND CONTENT_SHA256 = SHA2(CONCAT(SCHEMA_CONTENT, CHAR(10), UI_SCHEMA_CONTENT, CHAR(10), CUSTOM_SCRIPT_CONTENT), 256);
SET @rows22 = ROW_COUNT();
COMMIT;

SELECT @rows22 AS updated_rows, CONTENT_SHA256,
       CASE WHEN SHA2(CUSTOM_SCRIPT_CONTENT, 256) = @new22
             AND CONTENT_SHA256 = SHA2(CONCAT(SCHEMA_CONTENT, CHAR(10), UI_SCHEMA_CONTENT, CHAR(10), CUSTOM_SCRIPT_CONTENT), 256)
            THEN 'OK' ELSE 'CHECK_VERSION' END AS patch_status
FROM fm_form_version WHERE OID = @oid22;
