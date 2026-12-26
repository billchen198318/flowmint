-- MariaDB / FlowMint NEW-034. Run before deploying the application.
-- Existing grants retain node-only enforcement. Re-running preserves explicit choices.
ALTER TABLE flowmint.fm_workflow_delegation
    ADD COLUMN IF NOT EXISTS PROHIBIT_SELF_APPROVAL CHAR(1) NOT NULL DEFAULT 'N'
    AFTER ALLOW_REDELEGATE;

ALTER TABLE flowmint.fm_workflow_delegation
    ALTER COLUMN PROHIBIT_SELF_APPROVAL SET DEFAULT 'Y';

CREATE TABLE IF NOT EXISTS flowmint.fm_delegation_self_approval_log (
    OID CHAR(36) NOT NULL,
    TENANT_ID VARCHAR(36) NOT NULL,
    DELEGATION_ID VARCHAR(36) NOT NULL,
    OLD_VALUE CHAR(1) NULL,
    NEW_VALUE CHAR(1) NOT NULL,
    CUSERID VARCHAR(24) NOT NULL,
    CDATE DATETIME(3) NOT NULL,
    PRIMARY KEY (OID),
    KEY IDX_DELEGATION_SELF_LOG (TENANT_ID, DELEGATION_ID, CDATE)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
