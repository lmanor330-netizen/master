package com.fleetpro.audit;

/**
 * Marks system-generated records (alert engine state and alerts) that change too often to audit row by row;
 * their own tables are the history.
 */
public interface NotAudited {
}
