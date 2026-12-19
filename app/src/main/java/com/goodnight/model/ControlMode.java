package com.goodnight.model;

/**
 * 单个应用的互斥管控方案（同一应用最多只能启用其中之一）。
 */
public enum ControlMode {
    NONE,
    BLOCK_OPEN,
    TIMED_QUOTA,
    SCHEDULED_FREEZE;

    public static ControlMode fromName(String name) {
        if (name == null || name.isEmpty()) {
            return NONE;
        }
        try {
            return ControlMode.valueOf(name);
        } catch (IllegalArgumentException e) {
            return NONE;
        }
    }
}
