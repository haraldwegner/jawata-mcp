package org.jawata.mcp.runtime.profile;

/**
 * Sets one logger's level in a running JVM. The log-level revert of {@code profile log_level} sets the level back through this,
 * so a test can make that step fail the way a dropped JMX connection does (CI 2026-12-03, macOS: "Error unmarshaling return header",
 * the revert tried once and the target stayed at FINEST).
 */
@FunctionalInterface
public interface LevelSetter {

    /** Sets {@code loggerName} (empty for the root logger) of the JVM {@code pid} to {@code level}; throws when the JVM cannot be reached. */
    void set(long pid, String loggerName, String level) throws Exception;

    /** The real one: one short-lived JMX connection per call, through the platform logging MBean. */
    LevelSetter JMX = (pid, loggerName, level) -> JmxClient.withConnection(pid, mbs -> {
        mbs.invoke(JmxClient.LOGGING_MBEAN, "setLoggerLevel",
            new Object[] {loggerName, level}, new String[] {"java.lang.String", "java.lang.String"});
        return null;
    });
}
