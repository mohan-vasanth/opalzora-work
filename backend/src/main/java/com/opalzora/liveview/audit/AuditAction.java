package com.opalzora.liveview.audit;

/** Actions written to liveview.audit_logs. Later phases add admin data actions (customer, photo, report…). */
public enum AuditAction {
    LOGIN_SUCCEEDED,
    LOGIN_FAILED,
    LOGOUT,
    SESSION_REFRESH_FAILED,
    PASSWORD_CHANGED,
    PASSWORD_CHANGE_FAILED,
    PROJECT_ACCESS_DENIED,
    AUDIT_LOG_VIEWED
}
