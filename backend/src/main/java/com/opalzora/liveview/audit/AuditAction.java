package com.opalzora.liveview.audit;

/**
 * Actions written to liveview.audit_logs. Admin data actions carry the entity type, entity id and project id,
 * which is also how inspection changes can be reviewed until a dedicated history table is approved.
 */
public enum AuditAction {
    LOGIN_SUCCEEDED,
    LOGIN_FAILED,
    LOGOUT,
    SESSION_REFRESH_FAILED,
    PASSWORD_CHANGED,
    PASSWORD_CHANGE_FAILED,
    PROJECT_ACCESS_DENIED,
    AUDIT_LOG_VIEWED,
    // Phase 4A
    CUSTOMER_CREATED,
    CUSTOMER_UPDATED,
    CUSTOMER_DEACTIVATED,
    CUSTOMER_REACTIVATED,
    CUSTOMER_PASSWORD_RESET,
    // Phase 4B
    PROJECT_CREATED,
    PROJECT_UPDATED,
    PROJECT_STATUS_CHANGED,
    STAGE_UPDATED,
    // Phase 4C
    PHOTO_UPLOADED,
    PHOTO_UPDATED,
    PHOTO_DELETED,
    UPLOAD_REJECTED,
    // Phase 4D
    REPORT_CREATED,
    REPORT_UPDATED,
    // Phase 4E
    INSPECTION_CREATED,
    INSPECTION_UPDATED,
    CHECKLIST_CHANGED,
    INSPECTION_PHOTO_UPLOADED,
    INSPECTION_PHOTO_DELETED
}
